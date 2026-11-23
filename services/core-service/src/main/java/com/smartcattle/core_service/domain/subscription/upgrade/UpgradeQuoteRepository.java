package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;

@Repository
@RequiredArgsConstructor
class UpgradeQuoteRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final EntitlementPolicyCodec policies;

    record StoredQuote(String requestFingerprint, UpgradeQuoteDto view) { }
    record ExpiredLocal(UUID id, String fingerprint, UUID orderId) { }
    record FrozenQuote(UUID actorId, String fingerprint, UpgradeQuoteDto view, ServicePlanDto offer,
                       PolicySnapshot policy, List<UpgradeBasisRepository.PaidCoverage> sources) { }

    Optional<FrozenQuote> lock(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM subscription_upgrade_quotes WHERE farm_id=? AND id=? FOR UPDATE", (row, n) ->
                new FrozenQuote(row.getObject("actor_id", UUID.class), row.getString("request_fingerprint"), map(row).view(),
                        json.readValue(row.getString("target_offer"), ServicePlanDto.class),
                        new PolicySnapshot(row.getObject("target_plan_id", UUID.class), row.getLong("target_policy_revision"), policies.decode(row.getString("target_policy"))),
                        json.readValue(row.getString("source_manifest"), new TypeReference<List<UpgradeBasisRepository.PaidCoverage>>() { })), farm, id)
                .stream().findFirst();
    }

    void applied(UUID farm, UUID id, UUID order) {
        if (jdbc.update("UPDATE subscription_upgrade_quotes SET status='APPLIED',checkout_order_id=? WHERE id=? AND farm_id=? AND status='PREPARED' AND checkout_order_id IS NULL",
                order, id, farm) != 1) throw new IllegalStateException("Upgrade quote application lost its binding");
    }

    void cashApplied(UUID farm,UUID id,UUID order) {
        if (jdbc.update("UPDATE subscription_upgrade_quotes SET status='APPLIED' WHERE id=? AND farm_id=? AND status='CHECKOUT' AND checkout_order_id=?",
                id,farm,order)!=1) throw new IllegalStateException("Upgrade settlement lost its checkout binding");
    }

    Optional<StoredQuote> findByKey(UUID farm, UUID actor, String key) {
        return jdbc.query("SELECT * FROM subscription_upgrade_quotes WHERE farm_id=? AND actor_id=? AND idempotency_key=?",
                (row, n) -> map(row), farm, actor, key).stream().findFirst();
    }

    Optional<StoredQuote> find(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM subscription_upgrade_quotes WHERE farm_id=? AND id=?",
                (row, n) -> map(row), farm, id).stream().findFirst();
    }

    List<ExpiredLocal> expiredLocal(UUID farm, Instant now) {
        return jdbc.query("""
                SELECT q.id,q.request_fingerprint,q.checkout_order_id FROM subscription_upgrade_quotes q
                WHERE q.farm_id=? AND q.payment_deadline<=? AND (
                    (q.status='PREPARED' AND q.checkout_order_id IS NULL) OR
                    (q.status='CHECKOUT' AND EXISTS (
                        SELECT 1 FROM subscription_orders o WHERE o.id=q.checkout_order_id AND o.farm_id=q.farm_id
                          AND o.upgrade_quote_id=q.id AND o.operation='UPGRADE' AND o.expires_at<=q.payment_deadline
                          AND o.status IN ('PREPARED','EXPIRED') AND o.provider_order_code IS NULL
                          AND o.provider_channel IS NULL AND o.dispatch_token IS NULL AND o.dispatched_at IS NULL
                          AND o.provider_request IS NULL AND o.provider_link IS NULL AND o.provider_observation IS NULL
                          AND NOT EXISTS (SELECT 1 FROM subscription_payment_events e WHERE e.subscription_order_id=o.id)
                          AND NOT EXISTS (SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id)
                    )))
                FOR UPDATE OF q
                """, (row, n) -> new ExpiredLocal(row.getObject("id", UUID.class), row.getString("request_fingerprint"),
                        row.getObject("checkout_order_id", UUID.class)),
                farm, Timestamp.from(now));
    }

    /** The caller holds the farm and quote locks; any binding change rolls back the accompanying credit release. */
    void expireLocal(UUID farm, ExpiredLocal expired, Instant now) {
        if (expired.orderId()!=null && jdbc.update("""
                UPDATE subscription_orders o SET status='EXPIRED'
                WHERE o.farm_id=? AND o.id=? AND o.upgrade_quote_id=? AND o.operation='UPGRADE' AND o.expires_at<=?
                  AND o.status IN ('PREPARED','EXPIRED') AND o.provider_order_code IS NULL
                  AND o.provider_channel IS NULL AND o.dispatch_token IS NULL AND o.dispatched_at IS NULL
                  AND o.provider_request IS NULL AND o.provider_link IS NULL AND o.provider_observation IS NULL
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_events e WHERE e.subscription_order_id=o.id)
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id)
                """, farm, expired.orderId(), expired.id(), Timestamp.from(now))!=1) {
            throw new IllegalStateException("Upgrade checkout is no longer local-only");
        }
        if (jdbc.update("""
                UPDATE subscription_upgrade_quotes SET status='EXPIRED'
                WHERE farm_id=? AND id=? AND payment_deadline<=? AND checkout_order_id IS NOT DISTINCT FROM ?::uuid
                  AND ((status='PREPARED' AND checkout_order_id IS NULL) OR (status='CHECKOUT' AND checkout_order_id IS NOT NULL))
                """, farm, expired.id(), Timestamp.from(now), expired.orderId())!=1) {
            throw new IllegalStateException("Upgrade quote expiry lost its binding");
        }
    }

    boolean hasOpen(UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_upgrade_quotes WHERE farm_id=?
                    AND status IN ('PREPARED','CHECKOUT','REQUIRES_RECONCILIATION'))
                """, Boolean.class, farm));
    }

    void insert(UUID actor, String key, String requestHash, String sourceHash, ServicePlanDto offer, PolicySnapshot policy,
                List<UpgradeBasisRepository.PaidCoverage> sources, UpgradeQuoteDto view) {
        jdbc.update("""
                INSERT INTO subscription_upgrade_quotes(id,farm_id,actor_id,idempotency_key,request_fingerprint,
                    source_fingerprint,target_plan_id,target_plan_version,target_policy,target_policy_revision,
                    target_offer,source_manifest,response_snapshot,quoted_at,payment_deadline)
                VALUES (?,?,?,?,?,?,?,?,?::jsonb,?,?::jsonb,?::jsonb,?::jsonb,?,?)
                """, view.id(), view.farmId(), actor, key, requestHash, sourceHash, offer.id(), offer.version(),
                policies.encode(policy.policy()), policy.policyRevision(), json.writeValueAsString(offer),
                json.writeValueAsString(sources), json.writeValueAsString(view), Timestamp.from(view.quotedAt()),
                Timestamp.from(view.paymentDeadline()));
    }

    private StoredQuote map(ResultSet row) throws SQLException {
        var view = json.readValue(row.getString("response_snapshot"), UpgradeQuoteDto.class).withStatus(row.getString("status"));
        if (!view.id().equals(row.getObject("id", UUID.class)) || !view.farmId().equals(row.getObject("farm_id", UUID.class))) {
            throw new SQLException("Upgrade quote binding is inconsistent");
        }
        return new StoredQuote(row.getString("request_fingerprint"), view);
    }
}
