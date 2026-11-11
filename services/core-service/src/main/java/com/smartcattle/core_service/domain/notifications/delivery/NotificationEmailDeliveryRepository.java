package com.smartcattle.core_service.domain.notifications.delivery;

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
class NotificationEmailDeliveryRepository {
    private final JdbcTemplate jdbc;
    record Scope(UUID deliveryId, UUID eventId, UUID farmId, UUID userId, Instant expiresAt) { }
    record Bound(UUID deliveryId, UUID outboxId) { }
    List<Bound> boundDue(Instant now, int limit) {
        return jdbc.query("""
                SELECT b.delivery_id,b.outbox_id FROM notification_email_deliveries b
                JOIN notification_deliveries d ON d.id=b.delivery_id AND d.channel='EMAIL'
                WHERE d.state='PENDING' AND d.next_attempt_at<=? ORDER BY d.next_attempt_at,d.id LIMIT ?
                """, (r, n) -> new Bound(r.getObject("delivery_id", UUID.class), r.getObject("outbox_id", UUID.class)), Timestamp.from(now), limit);
    }
    List<UUID> due(Instant now, int limit) {
        return jdbc.queryForList("""
                SELECT d.id FROM notification_deliveries d WHERE d.channel='EMAIL' AND d.state='PENDING' AND d.next_attempt_at<=?
                  AND NOT EXISTS(SELECT 1 FROM notification_email_deliveries b WHERE b.delivery_id=d.id)
                ORDER BY d.next_attempt_at,d.id LIMIT ?
                """, UUID.class, Timestamp.from(now), limit);
    }
    Optional<Scope> scope(UUID id) {
        return jdbc.query("""
                SELECT d.id,d.event_id,d.farm_id,e.recipient_user_id,e.expires_at FROM notification_deliveries d
                JOIN notification_events e ON e.id=d.event_id AND e.farm_id=d.farm_id WHERE d.id=? AND d.channel='EMAIL'
                """, (r, n) -> new Scope(r.getObject("id", UUID.class), r.getObject("event_id", UUID.class),
                        r.getObject("farm_id", UUID.class), r.getObject("recipient_user_id", UUID.class), r.getTimestamp("expires_at").toInstant()), id)
                .stream().findFirst();
    }
    Optional<Scope> scopeForOutbox(UUID id) {
        return jdbc.queryForList("SELECT delivery_id FROM notification_email_deliveries WHERE outbox_id=?", UUID.class, id)
                .stream().findFirst().flatMap(this::scope);
    }
    void lock(Scope scope) {
        jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, scope.farmId());
        jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, scope.userId());
        jdbc.queryForList("SELECT id FROM notification_deliveries WHERE id=? AND channel='EMAIL' FOR UPDATE", UUID.class, scope.deliveryId());
    }
    boolean unboundDue(UUID id, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM notification_deliveries d WHERE d.id=? AND d.channel='EMAIL'
                  AND d.state='PENDING' AND d.next_attempt_at<=?
                  AND NOT EXISTS(SELECT 1 FROM notification_email_deliveries b WHERE b.delivery_id=d.id))
                """, Boolean.class, id, Timestamp.from(now)));
    }
    void state(UUID id, String state, Instant now) {
        jdbc.update("UPDATE notification_deliveries SET state=?,updated_at=? WHERE id=? AND channel='EMAIL'", state, Timestamp.from(now), id);
    }
    boolean pending(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT state='PENDING' FROM notification_deliveries WHERE id=? AND channel='EMAIL'", Boolean.class, id));
    }
    void defer(UUID id, Instant at) {
        jdbc.update("UPDATE notification_deliveries SET next_attempt_at=? WHERE id=? AND channel='EMAIL'", Timestamp.from(at), id);
    }
    void bind(Scope scope, UUID outbox, Instant at) {
        jdbc.update("INSERT INTO notification_email_deliveries(delivery_id,farm_id,outbox_id,created_at) VALUES (?,?,?,?)",
                scope.deliveryId(), scope.farmId(), outbox, Timestamp.from(at));
    }
}
