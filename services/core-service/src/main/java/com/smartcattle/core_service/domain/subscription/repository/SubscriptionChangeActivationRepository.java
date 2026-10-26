package com.smartcattle.core_service.domain.subscription.repository;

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
                SELECT id,farm_id,service_plan_id,effective_at,expires_at,status
                FROM farm_subscription_changes WHERE id=?
                """, (rs, row) -> new Change(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getTimestamp("effective_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), changeId);
    }

    public void lockFarm(UUID farmId) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farmId);
    }

    public List<Change> lockChange(Change change) {
        return jdbc.query("SELECT status,effective_at,expires_at FROM farm_subscription_changes WHERE id=? FOR UPDATE",
                (rs, row) -> new Change(change.id(), change.farmId(), change.planId(), rs.getTimestamp("effective_at").toInstant(),
                        rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), change.id());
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
        return jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=? AND status='ACTIVE'",
                        expiresAt, id);
    }

    public int expireActive(Timestamp expiresAt, UUID id) {
        return jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'",
                    expiresAt, id);
    }

    public int insertActive(UUID id, UUID farmId, UUID planId, Timestamp effectiveAt, Timestamp expiresAt) {
        return jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,auto_renew)
                VALUES (?,?,?,'ACTIVE',?,?,FALSE)
                """, id, farmId, planId, effectiveAt,
                expiresAt);
    }

    public int markApplied(Timestamp appliedAt, UUID id) {
        return jdbc.update("UPDATE farm_subscription_changes SET status='APPLIED',applied_at=? WHERE id=? AND status='SCHEDULED'",
                appliedAt, id);
    }

    public record Change(UUID id, UUID farmId, UUID planId, Instant effectiveAt, Instant expiresAt, String status) { }

    public record DueChange(UUID id, UUID farmId, Instant effectiveAt) { }

    public record Active(UUID id, UUID planId, Instant startedAt, Instant expiresAt) { }
}
