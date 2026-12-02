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
public class SubscriptionChangeActivationRepository {
    private final JdbcTemplate jdbc;

    /** Keep the locked-row due check on the same database clock as candidate selection. */
    public Instant currentTime() {
        return jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", Timestamp.class).toInstant();
    }

    public List<DueChange> firstDue(int limit) {
        return jdbc.query("""
                        SELECT id,farm_id,effective_at FROM farm_subscription_changes
                        WHERE status='SCHEDULED' AND effective_at<=CURRENT_TIMESTAMP
                        ORDER BY farm_id,effective_at,id LIMIT ?
                        """, (rs, row) -> new DueChange(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getTimestamp("effective_at").toInstant()),
                        limit);
    }

    public List<DueChange> dueAfter(DueChange cursor, int limit) {
        return jdbc.query("""
                        SELECT id,farm_id,effective_at FROM farm_subscription_changes
                        WHERE status='SCHEDULED' AND effective_at<=CURRENT_TIMESTAMP
                            AND (farm_id,effective_at,id)>(?,?,?)
                        ORDER BY farm_id,effective_at,id LIMIT ?
                        """, (rs, row) -> new DueChange(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getTimestamp("effective_at").toInstant()),
                        cursor.farmId(), Timestamp.from(cursor.effectiveAt()), cursor.id(), limit);
    }

    public void setLocalLockTimeout() {
        jdbc.execute("SET LOCAL lock_timeout = '1s'");
    }

    public List<Change> findChange(UUID changeId) {
        return jdbc.query("""
                SELECT c.id, c.farm_id, c.service_plan_id, c.effective_at, c.expires_at, c.status,
                       (o.offer ->> 'price')::numeric(14,2) AS contracted_price_vnd,
                       (o.offer ->> 'billingPeriodMonths')::int AS contracted_billing_period_months
                FROM farm_subscription_changes c
                LEFT JOIN subscription_orders o ON o.id = c.source_order_id
                WHERE c.id=?
                """, (rs, row) -> new Change(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getTimestamp("effective_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("status"),
                rs.getBigDecimal("contracted_price_vnd"),
                rs.getObject("contracted_billing_period_months", Integer.class)), changeId);
    }

    public void lockFarm(UUID farmId) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farmId);
    }

    public List<Change> lockChange(Change change) {
        return jdbc.query("SELECT status,effective_at,expires_at FROM farm_subscription_changes WHERE id=? FOR UPDATE",
                (rs, row) -> new Change(change.id(), change.farmId(), change.planId(), rs.getTimestamp("effective_at").toInstant(),
                        rs.getTimestamp("expires_at").toInstant(), rs.getString("status"),
                        change.contractedPriceVnd(), change.contractedBillingPeriodMonths()), change.id());
    }

    public List<Active> lockActive(UUID farmId) {
        return jdbc.query("""
                SELECT s.id,s.service_plan_id,s.started_at,s.expires_at
                FROM farm_subscriptions s
                WHERE s.farm_id=? AND s.status='ACTIVE'
                FOR UPDATE
                """, (rs, row) -> new Active(rs.getObject("id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()),
                farmId);
    }

    public int extendActive(Timestamp expiresAt, UUID id) {
        return extendActive(expiresAt, id, null, null);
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

    public int expireActive(Timestamp expiresAt, UUID id) {
        return jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'",
                    expiresAt, id);
    }

    public int insertActive(UUID id, UUID farmId, UUID planId, Timestamp effectiveAt, Timestamp expiresAt) {
        return insertActive(id, farmId, planId, effectiveAt, expiresAt, null, null);
    }

    public int insertActive(UUID id, UUID farmId, UUID planId, Timestamp effectiveAt, Timestamp expiresAt,
            BigDecimal contractedPriceVnd, Integer billingPeriodMonths) {
        return jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,auto_renew,
                    contracted_price_vnd,contracted_billing_period_months)
                VALUES (?,?,?,'ACTIVE',?,?,FALSE,?,?)
                """, id, farmId, planId, effectiveAt, expiresAt, contractedPriceVnd, billingPeriodMonths);
    }

    public int markApplied(Timestamp appliedAt, UUID id) {
        return jdbc.update("UPDATE farm_subscription_changes SET status='APPLIED',applied_at=? WHERE id=? AND status='SCHEDULED'",
                appliedAt, id);
    }

    public record Change(UUID id, UUID farmId, UUID planId, Instant effectiveAt, Instant expiresAt, String status,
            BigDecimal contractedPriceVnd, Integer contractedBillingPeriodMonths) {
        public Change(UUID id, UUID farmId, UUID planId, Instant effectiveAt, Instant expiresAt, String status) {
            this(id, farmId, planId, effectiveAt, expiresAt, status, null, null);
        }
    }

    public record DueChange(UUID id, UUID farmId, Instant effectiveAt) { }

    public record Active(UUID id, UUID planId, Instant startedAt, Instant expiresAt) { }
}
