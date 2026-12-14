package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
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

@Repository
@RequiredArgsConstructor
public class SubscriptionOrderRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EntitlementPolicyCodec policies;

    public void lockFarm(UUID farmId) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farmId);
    }

    private static final String SELECT_ORDER = """
            SELECT o.*, s.status AS settlement_status
            FROM subscription_orders o
            LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id = o.id
            WHERE o.owner_user_id IS NOT NULL
              AND (o.herd_size IS NOT NULL OR o.billing_period_months IS NOT NULL)
              AND o.operation IN ('PURCHASE','RENEW','CHANGE')
            """;

    public Optional<SubscriptionOrderDto> findByKey(UUID farm, UUID actor, String key, Instant now) {
        return jdbc.query(SELECT_ORDER + " AND o.farm_id=? AND o.actor_id=? AND o.idempotency_key=?",
                (rs, row) -> map(rs, now), farm, actor, key).stream().findFirst();
    }

    public Optional<SubscriptionOrderDto> find(UUID farm, UUID id, Instant now) {
        return jdbc.query(SELECT_ORDER + " AND o.farm_id=? AND o.id=?",
                (rs, row) -> map(rs, now), farm, id).stream().findFirst();
    }

    public List<SubscriptionOrderDto> list(UUID farm, UUID owner, Instant now, int size, long offset) {
        return jdbc.query(SELECT_ORDER + """
                AND o.farm_id=? AND o.owner_user_id=?
                ORDER BY o.created_at DESC,o.id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> map(rs, now), farm, owner, size, offset);
    }

    public long count(UUID farm, UUID owner) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM subscription_orders
                WHERE farm_id=? AND owner_user_id=?
                  AND (herd_size IS NOT NULL OR billing_period_months IS NOT NULL)
                  AND operation IN ('PURCHASE','RENEW','CHANGE')
                """, Long.class, farm, owner);
    }

    public void expireLocalOrders(UUID farm, Instant now) {
        // Only never-dispatched local orders may be expired without provider reconciliation.
        jdbc.update("UPDATE subscription_orders SET status='EXPIRED' WHERE farm_id=? AND status='PREPARED' AND expires_at<=?",
                farm, Timestamp.from(now));
    }

    /** The owner ends an order that never reached the provider; dispatched orders end only on provider evidence. */
    public void expireUnsent(UUID farm, UUID order) {
        jdbc.update("""
                UPDATE subscription_orders SET status='EXPIRED'
                WHERE farm_id=? AND id=? AND status='PREPARED' AND dispatch_token IS NULL
                """, farm, order);
    }

    /** Any settlement (applied or still being applied) means money arrived: the order can no longer be cancelled. */
    public boolean hasSettlement(UUID order) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM subscription_payment_settlements WHERE subscription_order_id=?)",
                Boolean.class, order));
    }

    public boolean hasUnresolved(UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1
                    FROM subscription_orders o
                    WHERE o.farm_id=?
                      AND o.owner_user_id IS NOT NULL
                      AND (o.herd_size IS NOT NULL OR o.billing_period_months IS NOT NULL)
                      AND o.status IN ('PREPARED','CREATING','PENDING','RECONCILIATION_REQUIRED')
                      AND NOT EXISTS (
                          SELECT 1
                          FROM subscription_payment_settlements s
                          WHERE s.subscription_order_id=o.id AND s.status='APPLIED'
                      )
                      AND (EXISTS (
                          SELECT 1 FROM subscription_payment_settlements s
                          WHERE s.subscription_order_id=o.id AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                      ) OR NOT COALESCE(
                          o.provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
                          AND o.provider_observation->'amountPaid'='0'::jsonb
                          AND o.provider_observation->'amountRemaining'=o.provider_observation->'amount', false))
                )
                """, Boolean.class, farm));
    }

    public void requireExplicitPolicyForDispatch(UUID farm, UUID order) {
        var snapshots = jdbc.query("""
                SELECT entitlement_policy_snapshot,
                       CASE WHEN operation IN ('PURCHASE','RENEW','CHANGE') AND owner_user_id=actor_id
                           AND (herd_size IS NOT NULL OR billing_period_months IN (1, 12))
                           THEN owner_user_id END AS purchase_owner,
                       operation<>'PURCHASE' AS bound_term,
                       herd_size, billing_period_months
                FROM subscription_orders
                WHERE id=? AND farm_id=? AND entitlement_policy_origin='EXPLICIT' AND entitlement_policy_revision>0
                """, (rs, row) -> new DispatchPolicy(rs.getString(1), rs.getObject(2, UUID.class), rs.getBoolean(3),
                        rs.getObject(4, Integer.class), rs.getObject(5, Integer.class)), order, farm);
        if (snapshots.size() != 1 || snapshots.getFirst().snapshot() == null) {
            throw new AppException(ErrorCode.CONFLICT, "A new payment dispatch requires an explicit purchased policy");
        }
        var policy = snapshots.getFirst();
        int schema = policies.decode(policy.snapshot()).schemaVersion();
        boolean validV3 = schema == 3 && policy.herdSize() != null;
        boolean validV4 = schema == 4 && policy.herdSize() == null
                && policy.billingPeriodMonths() != null
                && (policy.billingPeriodMonths() == 1 || policy.billingPeriodMonths() == 12);
        if ((!validV3 && !validV4) || policy.owner() == null) {
            throw new AppException(ErrorCode.CONFLICT, "A new payment dispatch requires an owner plan snapshot");
        }
        // Hold the same lock as prepare until the dispatch intent commits, including at expiry.
        OwnerPurchaseOrderRepository.lockPurchases(jdbc, policy.owner());
        if (!OwnerPurchaseOrderRepository.isCurrentOwner(jdbc, farm, policy.owner())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_orders o WHERE o.id=? AND o.farm_id=? AND o.owner_user_id=?
                    AND o.status='PREPARED' AND o.expires_at>clock_timestamp()
                    AND (o.operation='PURCHASE' OR EXISTS (
                        SELECT 1 FROM owner_term_renewal_orders r
                        JOIN owner_plan_terms t ON t.id=r.basis_term_id AND t.owner_user_id=o.owner_user_id
                        LEFT JOIN owner_plan_scheduled_changes c ON c.basis_term_id=t.id
                            AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                        WHERE o.operation='RENEW' AND r.subscription_order_id=o.id
                          AND c.id IS NOT DISTINCT FROM r.scheduled_change_id
                          AND COALESCE(c.target_plan_id,t.service_plan_id)=o.plan_id
                          AND (
                              (o.herd_size IS NOT NULL AND COALESCE(c.herd_size,t.herd_size)=o.herd_size)
                              OR (o.herd_size IS NULL AND COALESCE(c.target_billing_period_months,t.billing_period_months)=o.billing_period_months)
                          )
                          AND t.price_vnd>0 AND t.expires_at IS NOT NULL
                          AND t.effective_at<=clock_timestamp()
                          AND LEAST(t.expires_at,t.converted_at)=o.basis_expires_at
                          AND o.basis_expires_at+INTERVAL '168 hours'>clock_timestamp()
                        UNION ALL
                        SELECT 1 FROM owner_term_upgrade_orders u
                        JOIN owner_plan_terms t ON t.id=u.basis_term_id AND t.owner_user_id=o.owner_user_id
                        WHERE o.operation='CHANGE' AND u.subscription_order_id=o.id
                          AND t.price_vnd>0
                          AND COALESCE(t.full_period_price_vnd,t.price_vnd::bigint)<COALESCE(u.full_period_price_vnd,u.annual_price_vnd)
                          AND t.expires_at IS NOT NULL
                          AND t.effective_at<=clock_timestamp()
                          AND LEAST(t.expires_at,t.converted_at)=o.basis_expires_at
                          AND o.basis_expires_at>clock_timestamp()
                          AND NOT EXISTS (SELECT 1 FROM owner_plan_scheduled_changes c WHERE c.basis_term_id=t.id
                              AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL))))
                """, Boolean.class, order, farm, policy.owner()))) {
            if (policy.boundTerm()) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The order expired or its owner term changed");
            }
            throw new AppException(ErrorCode.CONFLICT, "Local order expired");
        }
    }

    private record DispatchPolicy(String snapshot, UUID owner, boolean boundTerm, Integer herdSize, Integer billingPeriodMonths) {}

    public record Offer(ServicePlanDto plan, long version, String status) { }

    public Offer lockOffer(UUID id) {
        return jdbc.query("""
                SELECT version,status,jsonb_build_object('id',id,'code',code,'name',name,'price',price,
                    'currency',currency,'billingPeriodMonths',billing_period_months,'defaultPlan',is_default,
                    'features',features,'limits',limits,'version',version)::text AS offer
                FROM service_plans WHERE id=? FOR UPDATE
                """, (rs, row) -> new Offer(decode(rs.getString("offer")), rs.getLong("version"), rs.getString("status")), id)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_FOUND));
    }

    public void insert(SubscriptionOrderDto order, UUID actor, String key, PolicySnapshot policy) {
        if (policy == null || !order.offer().id().equals(policy.planId())
                || policy.policyRevision() <= 0 || !actor.equals(order.ownerUserId())) {
            throw new AppException(ErrorCode.CONFLICT, "Order policy does not match the selected plan");
        }
        int schema = policy.policy().schemaVersion();
        boolean validV3 = schema == 3 && order.herdSize() != null && order.herdSize() >= 1 && order.herdSize() <= 1_000;
        boolean validV4 = schema == 4 && order.herdSize() == null && order.billingPeriodMonths() != null
                && (order.billingPeriodMonths() == 1 || order.billingPeriodMonths() == 12);
        if (!validV3 && !validV4) {
            throw new AppException(ErrorCode.CONFLICT, "Order policy does not match the selected plan");
        }
        try {
            jdbc.update("""
                    INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                        operation,offer,basis_expires_at,status,created_at,expires_at,
                        entitlement_policy_snapshot,entitlement_policy_revision,entitlement_policy_origin,
                        owner_user_id,herd_size,billing_period_months,quoted_price_revision)
                    VALUES (?,?,?,?,?,?,?,?::jsonb,?,'PREPARED',?,?,?::jsonb,?,'EXPLICIT',?,?,?,?)
                    """, order.id(), order.farmId(), actor, key, order.offer().id(), order.planVersion(),
                    order.operation().name(), json.writeValueAsString(order.offer()),
                    order.basisExpiresAt() == null ? null : Timestamp.from(order.basisExpiresAt()),
                    Timestamp.from(order.createdAt()), Timestamp.from(order.expiresAt()),
                    policies.encode(policy.policy()), policy.policyRevision(), order.ownerUserId(), order.herdSize(),
                    order.billingPeriodMonths(), order.quotedPriceRevision());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode order snapshot", exception);
        }
    }

    private ServicePlanDto decode(String value) throws SQLException {
        try { return json.readValue(value, ServicePlanDto.class); }
        catch (JsonProcessingException exception) { throw new SQLException("Invalid order offer", exception); }
    }

    private SubscriptionOrderDto map(ResultSet rs, Instant now) throws SQLException {
        Instant expiry = rs.getTimestamp("expires_at").toInstant();
        Timestamp basisExpiry = rs.getTimestamp("basis_expires_at");
        String status = rs.getString("status");
        if ("PREPARED".equals(status) && !expiry.isAfter(now)) status = "EXPIRED";
        ServicePlanDto offer = storedOffer(rs);
        String policy = rs.getString("entitlement_policy_snapshot");
        Timestamp resolved = rs.getTimestamp("checkout_resolved_at");
        Timestamp settled = rs.getTimestamp("settlement_applied_at");
        return new SubscriptionOrderDto(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getLong("plan_version"), Operation.valueOf(rs.getString("operation")), offer,
                basisExpiry == null ? null : basisExpiry.toInstant(),
                status, rs.getTimestamp("created_at").toInstant(), expiry,
                PolicyState.valueOf(rs.getString("entitlement_policy_origin")),
                policy == null ? null : new PolicySnapshot(offer.id(), rs.getLong("entitlement_policy_revision"), policies.decode(policy)),
                resolved == null ? null : resolved.toInstant(),
                settled == null ? null : settled.toInstant(),
                rs.getString("settlement_status"), rs.getObject("owner_user_id", UUID.class),
                rs.getObject("herd_size", Integer.class),
                rs.getObject("billing_period_months", Integer.class),
                rs.getObject("quoted_price_revision", Long.class));
    }

    private ServicePlanDto storedOffer(ResultSet rs) throws SQLException {
        ServicePlanDto offer = decode(rs.getString("offer"));
        // Older local snapshots lack this field; the persisted order version remains authoritative.
        return new ServicePlanDto(offer.id(), offer.code(), offer.name(), offer.price(), offer.currency(),
                offer.billingPeriodMonths(), offer.defaultPlan(), offer.features(), offer.limits(), rs.getLong("plan_version"));
    }
}
