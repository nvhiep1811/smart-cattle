package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionLifecycleDto.ScheduledChange;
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
public class SubscriptionCancellationRepository {
    private final JdbcTemplate jdbc;

    public Optional<SubscriptionCancellationDto> latest(UUID farm) {
        return jdbc.query("SELECT * FROM farm_subscription_cancellations WHERE farm_id=? "
                + "ORDER BY requested_at DESC,id DESC LIMIT 1", (rs, row) -> map(rs), farm).stream().findFirst();
    }

    public List<ScheduledChange> scheduledChanges(UUID farm) {
        return jdbc.query("""
                SELECT c.id,c.source_order_id,c.service_plan_id,p.name,c.effective_at,c.expires_at
                FROM farm_subscription_changes c JOIN service_plans p ON p.id=c.service_plan_id
                WHERE c.farm_id=? AND c.status IN ('SCHEDULED','RETRYABLE')
                ORDER BY c.effective_at,c.id
                """, (rs, row) -> new ScheduledChange(rs.getObject("id", UUID.class), rs.getObject("source_order_id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getString("name"),
                rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant()), farm);
    }

    public boolean hasPendingPayment(UUID farm) {
        // No row locks here: payment application locks settlement before farm.
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_payment_settlements
                WHERE farm_id=? AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE'))
                """, Boolean.class, farm));
    }

    public boolean hasUnresolvedCheckout(UUID farm) {
        // Only a server-validated, terminal, zero-paid observation resolves an
        // unpaid provider checkout. Local expiry alone proves nothing about it.
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_orders o
                WHERE o.farm_id=? AND o.status IN ('PREPARED','CREATING','PENDING','RECONCILIATION_REQUIRED')
                  AND NOT EXISTS(SELECT 1 FROM subscription_payment_settlements s
                    WHERE s.subscription_order_id=o.id AND s.status='APPLIED')
                  AND NOT COALESCE(
                    o.provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
                    AND o.provider_observation->'amountPaid'='0'::jsonb
                    AND o.provider_observation->'amountRemaining'=o.provider_observation->'amount', false))
                """, Boolean.class, farm));
    }

    public boolean hasScheduled(UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM farm_subscription_cancellations "
                + "WHERE farm_id=? AND status='SCHEDULED')", Boolean.class, farm));
    }

    public SubscriptionCancellationDto insert(UUID farm, UUID actor, UUID subscription, Instant expiry, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_subscription_cancellations
                (id,farm_id,subscription_id,requested_by,effective_at,requested_at,status)
                VALUES (?,?,?,?,?,?,'SCHEDULED')
                """, id, farm, subscription, actor, Timestamp.from(expiry), Timestamp.from(now));
        return new SubscriptionCancellationDto(id, subscription, expiry, now, "SCHEDULED", null, null);
    }

    public List<Due> due(Instant at, Due cursor, int limit) {
        return jdbc.query("""
                SELECT id,farm_id,effective_at FROM farm_subscription_cancellations
                WHERE status='SCHEDULED' AND effective_at<=?
                """ + (cursor == null ? "" : " AND (effective_at,id)>(?,?) ")
                + " ORDER BY effective_at,id LIMIT ?", (rs, row) -> new Due(rs.getObject("id", UUID.class),
                rs.getObject("farm_id", UUID.class), rs.getTimestamp("effective_at").toInstant()),
                cursor == null ? new Object[]{Timestamp.from(at), limit}
                        : new Object[]{Timestamp.from(at), Timestamp.from(cursor.effectiveAt()), cursor.id(), limit});
    }

    public Optional<SubscriptionCancellationDto> lock(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM farm_subscription_cancellations WHERE farm_id=? AND id=? FOR UPDATE",
                (rs, row) -> map(rs), farm, id).stream().findFirst();
    }

    public void resolve(UUID id, String status, String reason, Instant now) {
        jdbc.update("UPDATE farm_subscription_cancellations SET status=?,resolution=?,resolved_at=? "
                + "WHERE id=? AND status='SCHEDULED'", status, reason, Timestamp.from(now), id);
    }

    private SubscriptionCancellationDto map(ResultSet rs) throws SQLException {
        Timestamp resolved = rs.getTimestamp("resolved_at");
        return new SubscriptionCancellationDto(rs.getObject("id", UUID.class), rs.getObject("subscription_id", UUID.class),
                rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("requested_at").toInstant(),
                rs.getString("status"), resolved == null ? null : resolved.toInstant(), rs.getString("resolution"));
    }

    public record Due(UUID id, UUID farmId, Instant effectiveAt) { }
}
