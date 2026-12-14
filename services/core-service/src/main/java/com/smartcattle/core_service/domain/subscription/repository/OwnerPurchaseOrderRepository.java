package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPolicy;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class OwnerPurchaseOrderRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EntitlementPolicyCodec policyCodec;

    public record Pricing(PlanFormula formula, long revision) {}
    public record FixedPeriodOffer(UUID planId, String code, String name, boolean defaultPlan, Integer tierRank,
            FixedPlanPolicy policy, long policyRevision, int billingPeriodMonths, long priceVnd, long priceRevision) {}
    public record RenewalBasis(UUID id, UUID planId, Integer herdSize, Instant endsAt,
            int billingPeriodMonths, long fullPeriodPriceVnd, Instant startsAt, int schemaVersion) {
        public RenewalBasis(UUID id, UUID planId, int herdSize, Instant endsAt) {
            this(id, planId, herdSize, endsAt, 12, 0L, null, 3);
        }
    }

    /** Both preparation and settlement acquire this after locking the selected farm. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockPurchases(UUID owner) {
        lockPurchases(jdbc, owner);
    }

    static void lockPurchases(JdbcTemplate jdbc, UUID owner) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, "owner-purchase:" + owner);
    }

    public boolean isCurrentOwner(UUID farm, UUID owner) {
        return isCurrentOwner(jdbc, farm, owner);
    }

    static boolean isCurrentOwner(JdbcTemplate jdbc, UUID farm, UUID owner) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT count(*)=1 AND COALESCE(bool_or(user_id=?),false)
                FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE'
                """, Boolean.class, owner, farm));
    }

    public boolean isFixedPeriodPlan(UUID planId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM service_plans WHERE id=? AND pricing_model='FIXED_PERIOD')
                """, Boolean.class, planId));
    }

    public Optional<FixedPeriodOffer> fixedPeriodOffer(UUID planId, int billingPeriodMonths) {
        return jdbc.query("""
                SELECT p.id, p.code, p.name, p.is_default, p.tier_rank, p.fixed_policy::text, p.fixed_policy_revision,
                       pp.billing_period_months, pp.price_vnd, pp.price_revision
                FROM service_plans p
                JOIN service_plan_period_prices pp ON pp.service_plan_id = p.id
                WHERE p.id = ?
                  AND p.status = 'ACTIVE'
                  AND p.currency = 'VND'
                  AND p.pricing_model = 'FIXED_PERIOD'
                  AND p.fixed_policy IS NOT NULL
                  AND p.fixed_policy_revision > 0
                  AND pp.billing_period_months = ?
                  AND pp.status = 'ACTIVE'
                """, (rs, row) -> new FixedPeriodOffer(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                rs.getBoolean("is_default"),
                rs.getObject("tier_rank", Integer.class),
                FixedPlanPolicy.fromEntitlementPolicy(policyCodec.decode(rs.getString("fixed_policy"))),
                rs.getLong("fixed_policy_revision"),
                rs.getInt("billing_period_months"),
                rs.getLong("price_vnd"),
                rs.getLong("price_revision")), planId, billingPeriodMonths).stream().findFirst();
    }

    public Optional<Pricing> pricing(UUID plan) {
        return jdbc.query("""
                SELECT formula::text,formula_revision FROM service_plans WHERE id=? AND formula IS NOT NULL
                """, (rs, row) -> {
            try {
                return new Pricing(json.readValue(rs.getString(1), PlanFormula.class), rs.getLong(2));
            } catch (JsonProcessingException failure) {
                throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The plan formula is invalid");
            }
        }, plan).stream().findFirst();
    }

    public boolean hasUnresolved(UUID owner, Instant at) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_orders o
                    WHERE o.owner_user_id=? AND o.settlement_applied_at IS NULL
                      AND (EXISTS (SELECT 1 FROM subscription_payment_settlements s
                            WHERE s.subscription_order_id=o.id
                              AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE','REQUIRES_RECONCILIATION'))
                        OR (o.checkout_resolved_at IS NULL AND
                            ((o.status='PREPARED' AND o.expires_at>?)
                              OR o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED'))
                            AND NOT COALESCE(o.provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
                              AND o.provider_observation->'amountPaid'='0'::jsonb
                              AND o.provider_observation->'amountRemaining'=o.provider_observation->'amount',false))))
                """, Boolean.class, owner, Timestamp.from(at)));
    }

    public boolean hasPaidCoverage(UUID owner, Instant at) {
        Timestamp time = Timestamp.from(at);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms t
                    WHERE t.owner_user_id=? AND (t.price_vnd>0 OR t.expires_at IS NOT NULL)
                      AND NOT isempty(tstzrange(t.effective_at,LEAST(t.expires_at,t.converted_at),'[)'))
                      AND (LEAST(t.expires_at,t.converted_at) IS NULL OR LEAST(t.expires_at,t.converted_at)>?
                           OR (t.price_vnd>0 AND t.expires_at>?
                               AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at))))
                """, Boolean.class, owner, time, Timestamp.from(at.minus(OwnerPlanTermRepository.GRACE))));
    }

    public Optional<RenewalBasis> renewalBasis(UUID owner, Instant at) {
        return jdbc.query("""
                SELECT id,service_plan_id,herd_size,LEAST(expires_at,converted_at) AS ends_at,
                       billing_period_months,COALESCE(full_period_price_vnd,price_vnd::bigint) AS full_period_price_vnd,
                       effective_at,(policy_snapshot->>'schemaVersion')::int AS schema_version
                FROM owner_plan_terms
                WHERE owner_user_id=? AND price_vnd>0 AND expires_at IS NOT NULL
                  AND tstzrange(effective_at,LEAST(expires_at,converted_at),'[)') @> ?::timestamptz
                """, this::renewalBasis, owner, Timestamp.from(at)).stream().findFirst();
    }

    public Optional<RenewalBasis> renewalBasisIncludingGrace(UUID owner, Instant at) {
        return renewalBasis(owner, at).or(() -> jdbc.query("""
                SELECT t.id,t.service_plan_id,t.herd_size,t.expires_at AS ends_at,
                       t.billing_period_months,COALESCE(t.full_period_price_vnd,t.price_vnd::bigint) AS full_period_price_vnd,
                       t.effective_at,(t.policy_snapshot->>'schemaVersion')::int AS schema_version
                FROM owner_plan_terms t
                WHERE t.owner_user_id=? AND t.price_vnd>0 AND t.expires_at>? AND t.expires_at<=?
                  AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at)
                  AND NOT EXISTS (SELECT 1 FROM owner_plan_terms active
                      WHERE active.owner_user_id=t.owner_user_id
                        AND tstzrange(active.effective_at,LEAST(active.expires_at,active.converted_at),'[)') @> ?::timestamptz)
                ORDER BY t.expires_at DESC LIMIT 1
                """, this::renewalBasis, owner, Timestamp.from(at.minus(OwnerPlanTermRepository.GRACE)),
                Timestamp.from(at), Timestamp.from(at)).stream().findFirst());
    }

    public void bindRenewal(UUID farm, UUID owner, UUID order, UUID basis, UUID scheduledChange) {
        int inserted = jdbc.update("""
                INSERT INTO owner_term_renewal_orders(subscription_order_id,basis_term_id,scheduled_change_id)
                SELECT o.id,t.id,c.id FROM subscription_orders o
                JOIN owner_plan_terms t ON t.owner_user_id=o.owner_user_id AND t.id=?
                LEFT JOIN owner_plan_scheduled_changes c ON c.basis_term_id=t.id
                    AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                WHERE o.farm_id=? AND o.owner_user_id=? AND o.id=? AND o.operation='RENEW'
                  AND c.id IS NOT DISTINCT FROM ?::uuid
                  AND COALESCE(c.target_plan_id,t.service_plan_id)=o.plan_id
                  AND (
                      (o.herd_size IS NOT NULL AND COALESCE(c.herd_size,t.herd_size)=o.herd_size)
                      OR (o.herd_size IS NULL AND COALESCE(c.target_billing_period_months,t.billing_period_months)=o.billing_period_months)
                  )
                  AND t.price_vnd>0 AND t.expires_at IS NOT NULL
                  AND t.effective_at<=o.created_at AND LEAST(t.expires_at,t.converted_at)=o.basis_expires_at
                """, basis, farm, owner, order, scheduledChange);
        if (inserted != 1) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner term for renewal changed");
        }
    }

    public Optional<RenewalBasis> lockedRenewalBasis(UUID farm, UUID owner, UUID order) {
        return jdbc.query("""
                SELECT t.id,t.service_plan_id,t.herd_size,o.basis_expires_at AS ends_at,
                       t.billing_period_months,COALESCE(t.full_period_price_vnd,t.price_vnd::bigint) AS full_period_price_vnd,
                       t.effective_at,(t.policy_snapshot->>'schemaVersion')::int AS schema_version
                FROM subscription_orders o JOIN owner_term_renewal_orders r ON r.subscription_order_id=o.id
                JOIN owner_plan_terms t ON t.id=r.basis_term_id AND t.owner_user_id=o.owner_user_id
                LEFT JOIN owner_plan_scheduled_changes c ON c.basis_term_id=t.id
                    AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                WHERE o.farm_id=? AND o.owner_user_id=? AND o.id=? AND o.operation='RENEW'
                  AND t.price_vnd>0 AND t.expires_at IS NOT NULL AND t.effective_at<=o.created_at
                  AND o.created_at<o.basis_expires_at+INTERVAL '168 hours'
                  AND LEAST(t.expires_at,t.converted_at)=o.basis_expires_at
                  AND c.id IS NOT DISTINCT FROM r.scheduled_change_id
                  AND COALESCE(c.target_plan_id,t.service_plan_id)=o.plan_id
                  AND (
                      (o.herd_size IS NOT NULL AND COALESCE(c.herd_size,t.herd_size)=o.herd_size)
                      OR (o.herd_size IS NULL AND COALESCE(c.target_billing_period_months,t.billing_period_months)=o.billing_period_months)
                  )
                FOR UPDATE OF t
                """, this::renewalBasis, farm, owner, order).stream().findFirst();
    }

    public boolean hasRenewalOrOverlappingTerm(UUID owner, RenewalBasis basis, Instant nextEnd) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms t
                    WHERE t.owner_user_id=? AND (
                        tstzrange(t.effective_at,LEAST(t.expires_at,t.converted_at),'[)')
                            && tstzrange(?::timestamptz,?::timestamptz,'[)')
                        OR EXISTS (SELECT 1 FROM owner_term_renewal_orders r
                            WHERE r.basis_term_id=? AND r.subscription_order_id=t.source_order_id)))
                """, Boolean.class, owner, Timestamp.from(basis.endsAt()), Timestamp.from(nextEnd), basis.id()));
    }

    private RenewalBasis renewalBasis(ResultSet row, int index) throws SQLException {
        return new RenewalBasis(
                row.getObject("id", UUID.class),
                row.getObject("service_plan_id", UUID.class),
                row.getObject("herd_size", Integer.class),
                row.getTimestamp("ends_at").toInstant(),
                row.getInt("billing_period_months"),
                row.getLong("full_period_price_vnd"),
                row.getTimestamp("effective_at").toInstant(),
                row.getInt("schema_version"));
    }
}
