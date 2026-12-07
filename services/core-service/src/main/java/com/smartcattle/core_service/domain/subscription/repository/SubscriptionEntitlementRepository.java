package com.smartcattle.core_service.domain.subscription.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SubscriptionEntitlementRepository {
    private final JdbcTemplate jdbc;

    public void lockFarm(UUID farmId) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farmId);
    }

    public List<Active> lockActive(UUID farmId) {
        return jdbc.query("""
                SELECT s.id,s.service_plan_id,s.started_at,s.expires_at,p.is_default
                FROM farm_subscriptions s
                JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.farm_id=? AND s.status='ACTIVE'
                FOR UPDATE
                """,
                (rs, row) -> new Active(rs.getObject("id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                        rs.getTimestamp("started_at").toInstant(),
                        rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                        rs.getBoolean("is_default")),
                farmId);
    }

    public List<UUID> supersedeCancellations(Timestamp now, UUID farmId) {
        return jdbc.query("""
                UPDATE farm_subscription_cancellations
                SET status='SUPERSEDED',resolution='PAYMENT_APPLIED',resolved_at=?
                WHERE farm_id=? AND status='SCHEDULED'
                RETURNING id
                """, (rs, row) -> rs.getObject(1, UUID.class), now, farmId);
    }

    public Timestamp cancellationEffectiveAt(UUID cancellationId) {
        return jdbc.queryForObject(
                    "SELECT effective_at FROM farm_subscription_cancellations WHERE id=?",
                    Timestamp.class, cancellationId);
    }

    public Boolean hasCancelledBasis(UUID farmId, UUID basis, Timestamp now, boolean defaultPlan, boolean elapsedBasis) {
        return jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_subscription_cancellations
                WHERE farm_id=? AND subscription_id=? AND effective_at<=?
                  AND ((status='APPLIED' AND ?=true) OR (status='SCHEDULED' AND ?=true)))
                """, Boolean.class, farmId, basis, now,
                defaultPlan, elapsedBasis);
    }

    public int extendActive(Timestamp expiresAt, UUID id) {
        return jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=? AND status='ACTIVE'",
                expiresAt, id);
    }

    public int extendActive(Timestamp expiresAt, UUID id, BigDecimal contractedPriceVnd, Integer billingPeriodMonths) {
        return jdbc.update("""
                UPDATE farm_subscriptions
                SET expires_at=?,
                    contracted_price_vnd=COALESCE(?, contracted_price_vnd),
                    contracted_billing_period_months=COALESCE(?, contracted_billing_period_months)
                WHERE id=? AND status='ACTIVE'
                """, expiresAt, contractedPriceVnd, billingPeriodMonths, id);
    }

    public List<ScheduledChange> lockScheduledChanges(UUID farmId) {
        return jdbc.query("""
                        SELECT id,effective_at,expires_at FROM farm_subscription_changes
                        WHERE farm_id=? AND status='SCHEDULED' FOR UPDATE
                        """,
                (rs, row) -> new ScheduledChange(rs.getObject("id", UUID.class),
                        rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant()),
                farmId);
    }

    public int shiftScheduledChange(Timestamp effectiveAt, Timestamp expiresAt, UUID id) {
        return jdbc.update("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE id=? AND status='SCHEDULED'",
                    effectiveAt,
                    expiresAt, id);
    }

    public Timestamp queuedExpiry(UUID farmId) {
        return jdbc.queryForObject("""
                SELECT MAX(expires_at) FROM farm_subscription_changes
                WHERE farm_id=? AND status='SCHEDULED'
                """, Timestamp.class, farmId);
    }

    public int insertScheduledChange(UUID id, UUID farmId, UUID orderId, UUID planId, Timestamp effectiveAt, Timestamp expiresAt, Timestamp now) {
        return jdbc.update(
                """
                        INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                        VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                        ON CONFLICT (source_order_id) DO NOTHING
                        """,
                id, farmId, orderId, planId,
                effectiveAt, expiresAt,
                now);
    }

    public int expireActive(Timestamp expiresAt, UUID id) {
        return jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'",
                expiresAt, id);
    }

    public int insertActive(UUID id, UUID farmId, UUID planId, Timestamp startedAt, Timestamp expiresAt) {
        return insertActive(id, farmId, planId, startedAt, expiresAt, null, null);
    }

    public int insertActive(UUID id, UUID farmId, UUID planId, Timestamp startedAt, Timestamp expiresAt,
            BigDecimal contractedPriceVnd, Integer billingPeriodMonths) {
        return jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,auto_renew,
                    contracted_price_vnd,contracted_billing_period_months)
                VALUES (?,?,?,'ACTIVE',?,?,FALSE,?,?)
                """, id, farmId, planId, startedAt, expiresAt, contractedPriceVnd, billingPeriodMonths);
    }

    public record Active(UUID id, UUID planId, Instant startedAt, Instant expiresAt, boolean defaultPlan) {
    }

    public record ScheduledChange(UUID id, Instant effectiveAt, Instant expiresAt) {
    }
}
