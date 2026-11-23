package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.domain.notifications.delivery.NotificationPushDeliveryRepository.Scope;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class NotificationRetentionRepository {
    private final JdbcTemplate jdbc;

    int redactEvents(Instant now, int limit) {
        Timestamp cutoff = Timestamp.from(now.minus(Duration.ofDays(30)));
        return jdbc.update("""
                WITH targets AS (
                    SELECT e.id FROM notification_events e
                    WHERE e.payload_redacted_at IS NULL AND e.expires_at<=? AND e.created_at<=?
                      AND NOT EXISTS (SELECT 1 FROM notification_deliveries d WHERE d.event_id=e.id
                          AND (d.state IN ('PENDING','LEASED') OR d.updated_at>?))
                      AND NOT EXISTS (SELECT 1 FROM notification_push_deliveries p
                          JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.event_id=e.id
                          AND (p.state IN ('PENDING','LEASED','HANDED_OFF') OR p.updated_at>?))
                      AND NOT EXISTS (SELECT 1 FROM notification_push_tickets t
                          JOIN notification_push_deliveries p ON p.id=t.push_delivery_id
                          JOIN notification_deliveries d ON d.id=p.delivery_id WHERE d.event_id=e.id
                          AND t.state IN ('PENDING','LEASED'))
                      AND NOT EXISTS (SELECT 1 FROM notification_email_deliveries b
                          JOIN notification_deliveries d ON d.id=b.delivery_id
                          JOIN email_outbox o ON o.id=b.outbox_id WHERE d.event_id=e.id
                          AND (o.status IN ('PENDING','SENDING') OR o.updated_at>?))
                    ORDER BY e.expires_at,e.id LIMIT ? FOR UPDATE OF e SKIP LOCKED
                )
                UPDATE notification_events e SET event_params='{}'::jsonb,payload_redacted_at=?
                FROM targets t WHERE e.id=t.id
                """, cutoff, cutoff, cutoff, cutoff, cutoff, limit, Timestamp.from(now));
    }

    List<UUID> receiptsDue(Instant now, int limit) {
        return jdbc.queryForList("""
                SELECT id FROM notification_push_tickets WHERE receipt_redacted_at IS NULL
                  AND (state NOT IN ('PENDING','LEASED') OR receipt_deadline<=?)
                  AND (state<>'LEASED' OR lease_until<=?) ORDER BY receipt_deadline,id LIMIT ?
                """, UUID.class, Timestamp.from(now), Timestamp.from(now), limit);
    }

    /** Match the worker's lock order; a busy tenant or row gets a later tick, not a long wait. */
    boolean tryLockReceiptScope(Scope scope, UUID attempt, UUID ticket) {
        return lock("SELECT id FROM farms WHERE id=? FOR UPDATE SKIP LOCKED", scope.farmId())
                && lock("SELECT id FROM users WHERE id=? FOR UPDATE SKIP LOCKED", scope.userId())
                && lock("SELECT id FROM notification_deliveries WHERE id=? FOR UPDATE SKIP LOCKED", scope.deliveryId())
                && lock("SELECT id FROM notification_push_deliveries WHERE id=? FOR UPDATE SKIP LOCKED", attempt)
                && lock("SELECT id FROM notification_push_tickets WHERE id=? FOR UPDATE SKIP LOCKED", ticket);
    }
    private boolean lock(String sql, UUID id) { return !jdbc.queryForList(sql, UUID.class, id).isEmpty(); }

    boolean redactReceipt(UUID id, Instant now) {
        return jdbc.update("""
                UPDATE notification_push_tickets SET provider_receipt_id=NULL,receipt_redacted_at=?,
                    state=CASE WHEN state IN ('PENDING','LEASED') THEN 'UNKNOWN' ELSE state END,
                    last_failure=CASE WHEN state IN ('PENDING','LEASED') THEN 'INVALID_RESPONSE' ELSE last_failure END,
                    lease_token=NULL,lease_until=NULL
                WHERE id=? AND receipt_redacted_at IS NULL
                  AND (state NOT IN ('PENDING','LEASED') OR receipt_deadline<=?)
                  AND (state<>'LEASED' OR lease_until<=?)
                """, Timestamp.from(now), id, Timestamp.from(now), Timestamp.from(now)) == 1;
    }
}
