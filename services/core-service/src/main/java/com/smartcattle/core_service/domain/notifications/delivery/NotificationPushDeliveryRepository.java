package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.domain.notifications.api.PushInstallations.Reference;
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
class NotificationPushDeliveryRepository {
    private final JdbcTemplate jdbc;
    record Scope(UUID deliveryId, UUID eventId, UUID farmId, UUID userId, Instant expiresAt) { }
    record Attempt(UUID id, Scope scope, Reference reference, String state, int sendAttempts, UUID leaseToken, Instant leaseUntil) { }
    record ReceiptRow(UUID id, UUID attemptId, int sendSequence, String receiptId, String state, int pollAttempts,
            UUID leaseToken, Instant leaseUntil, Instant nextPollAt, Instant deadline) { }

    List<UUID> parentsDue(Instant now, int limit) {
        return jdbc.queryForList("SELECT id FROM notification_deliveries WHERE channel='PUSH' AND state='PENDING' AND destinations_bound_at IS NULL AND next_attempt_at<=? ORDER BY next_attempt_at,id LIMIT ?",
                UUID.class, Timestamp.from(now), limit);
    }
    Optional<Scope> scope(UUID parent) {
        return jdbc.query("""
                SELECT d.id,e.id AS event_id,e.farm_id,e.recipient_user_id,e.expires_at FROM notification_deliveries d
                JOIN notification_events e ON e.id=d.event_id AND e.farm_id=d.farm_id WHERE d.id=? AND d.channel='PUSH'
                """, (r, n) -> new Scope(r.getObject("id", UUID.class), r.getObject("event_id", UUID.class),
                        r.getObject("farm_id", UUID.class), r.getObject("recipient_user_id", UUID.class), r.getTimestamp("expires_at").toInstant()), parent).stream().findFirst();
    }
    void lockScope(Scope scope) {
        jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, scope.farmId());
        jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, scope.userId());
        jdbc.queryForList("SELECT id FROM notification_deliveries WHERE id=? AND channel='PUSH' FOR UPDATE", UUID.class, scope.deliveryId());
    }
    boolean unboundDue(UUID parent, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT state='PENDING' AND destinations_bound_at IS NULL AND next_attempt_at<=? FROM notification_deliveries WHERE id=?", Boolean.class, Timestamp.from(now), parent));
    }
    void parentState(UUID id, String state, Instant at) {
        jdbc.update("UPDATE notification_deliveries SET state=?,updated_at=? WHERE id=? AND channel='PUSH'", state, Timestamp.from(at), id);
    }
    void deferParent(UUID id, Instant at) { jdbc.update("UPDATE notification_deliveries SET next_attempt_at=? WHERE id=? AND channel='PUSH'", Timestamp.from(at), id); }
    void bind(Scope scope, List<Reference> destinations, Instant at) {
        for (var ref : destinations) jdbc.update("""
                INSERT INTO notification_push_deliveries(id,delivery_id,installation_id,binding_generation,token_fingerprint,state,next_attempt_at,created_at,updated_at)
                VALUES (?,?,?,?,?,'PENDING',?,?,?) ON CONFLICT(delivery_id,installation_id) DO NOTHING
                """, UUID.randomUUID(), scope.deliveryId(), ref.id(), ref.generation(), ref.fingerprint(), Timestamp.from(at), Timestamp.from(at), Timestamp.from(at));
        jdbc.update("UPDATE notification_deliveries SET destinations_bound_at=?,updated_at=? WHERE id=? AND channel='PUSH'", Timestamp.from(at), Timestamp.from(at), scope.deliveryId());
        if (destinations.isEmpty()) parentState(scope.deliveryId(), "CANCELLED", at);
    }
    List<UUID> attemptsDue(Instant now, int limit) {
        return jdbc.queryForList("""
                SELECT id FROM notification_push_deliveries WHERE (state='PENDING' AND next_attempt_at<=?)
                    OR (state='LEASED' AND lease_until<=?) ORDER BY next_attempt_at,id LIMIT ?
                """, UUID.class, Timestamp.from(now), Timestamp.from(now), limit);
    }
    Optional<Attempt> attempt(UUID id, boolean lock) {
        return jdbc.query("""
                SELECT p.*,d.event_id,d.farm_id,e.recipient_user_id,e.expires_at FROM notification_push_deliveries p
                JOIN notification_deliveries d ON d.id=p.delivery_id AND d.channel='PUSH'
                JOIN notification_events e ON e.id=d.event_id AND e.farm_id=d.farm_id WHERE p.id=?
                """ + (lock ? " FOR UPDATE OF p" : ""), (r, n) -> new Attempt(r.getObject("id", UUID.class),
                        new Scope(r.getObject("delivery_id", UUID.class), r.getObject("event_id", UUID.class), r.getObject("farm_id", UUID.class),
                                r.getObject("recipient_user_id", UUID.class), r.getTimestamp("expires_at").toInstant()),
                        new Reference(r.getObject("installation_id", UUID.class), r.getObject("recipient_user_id", UUID.class),
                                r.getLong("binding_generation"), r.getBytes("token_fingerprint")), r.getString("state"), r.getInt("send_attempts"),
                        r.getObject("lease_token", UUID.class), r.getTimestamp("lease_until") == null ? null : r.getTimestamp("lease_until").toInstant()), id).stream().findFirst();
    }
    boolean due(UUID id, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT (state='PENDING' AND next_attempt_at<=?) OR (state='LEASED' AND lease_until<=?) FROM notification_push_deliveries WHERE id=?",
                Boolean.class, Timestamp.from(now), Timestamp.from(now), id));
    }
    void lease(UUID id, UUID lease, Instant now, Instant until) {
        jdbc.update("UPDATE notification_push_deliveries SET state='LEASED',send_attempts=send_attempts+1,lease_token=?,lease_until=?,updated_at=? WHERE id=?", lease, Timestamp.from(until), Timestamp.from(now), id);
    }
    void state(UUID id, String state, String failure, Instant next, Instant now) {
        jdbc.update("UPDATE notification_push_deliveries SET state=?,last_failure=?,next_attempt_at=?,lease_token=null,lease_until=null,updated_at=? WHERE id=?", state, failure, Timestamp.from(next), Timestamp.from(now), id);
    }
    boolean ticket(UUID id, int sequence, String receipt, Instant now, Instant pollAt, Instant deadline) {
        return jdbc.update("""
                INSERT INTO notification_push_tickets(id,push_delivery_id,send_sequence,provider_receipt_id,state,next_poll_at,handed_off_at,receipt_deadline)
                VALUES (?,?,?,?,'PENDING',?,?,?) ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), id, sequence, receipt, Timestamp.from(pollAt), Timestamp.from(now), Timestamp.from(deadline)) == 1;
    }
    List<UUID> receiptsDue(Instant now, int limit) {
        return jdbc.queryForList("SELECT id FROM notification_push_tickets WHERE (state='PENDING' AND next_poll_at<=?) OR (state='LEASED' AND lease_until<=?) ORDER BY next_poll_at,id LIMIT ?",
                UUID.class, Timestamp.from(now), Timestamp.from(now), limit);
    }
    Optional<ReceiptRow> receipt(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM notification_push_tickets WHERE id=?" + (lock ? " FOR UPDATE" : ""), (r, n) -> new ReceiptRow(
                r.getObject("id", UUID.class), r.getObject("push_delivery_id", UUID.class), r.getInt("send_sequence"),
                r.getString("provider_receipt_id"), r.getString("state"), r.getInt("poll_attempts"), r.getObject("lease_token", UUID.class),
                r.getTimestamp("lease_until") == null ? null : r.getTimestamp("lease_until").toInstant(),
                r.getTimestamp("next_poll_at").toInstant(), r.getTimestamp("receipt_deadline").toInstant()), id).stream().findFirst();
    }
    void leaseReceipt(UUID id, UUID lease, Instant until) {
        jdbc.update("UPDATE notification_push_tickets SET state='LEASED',poll_attempts=poll_attempts+1,lease_token=?,lease_until=? WHERE id=?", lease, Timestamp.from(until), id);
    }
    void receiptState(UUID id, String state, String failure, Instant next) {
        jdbc.update("UPDATE notification_push_tickets SET state=?,last_failure=?,lease_token=null,lease_until=null,next_poll_at=? WHERE id=?", state, failure, Timestamp.from(next), id);
    }
    void summarize(UUID parent, Instant now) {
        jdbc.update("""
                UPDATE notification_deliveries d SET state=CASE
                    WHEN EXISTS(SELECT 1 FROM notification_push_deliveries p WHERE p.delivery_id=d.id AND p.state IN ('PENDING','LEASED')) THEN 'PENDING'
                    WHEN EXISTS(SELECT 1 FROM notification_push_deliveries p WHERE p.delivery_id=d.id AND p.state IN ('HANDED_OFF','RECEIPT_UNKNOWN')) THEN 'HANDED_OFF'
                    WHEN EXISTS(SELECT 1 FROM notification_push_deliveries p WHERE p.delivery_id=d.id AND p.state='FAILED') THEN 'FAILED'
                    WHEN EXISTS(SELECT 1 FROM notification_push_deliveries p WHERE p.delivery_id=d.id AND p.state='RECEIPT_OK') THEN 'RECEIPT_OK'
                    WHEN EXISTS(SELECT 1 FROM notification_push_deliveries p WHERE p.delivery_id=d.id AND p.state='EXPIRED') THEN 'EXPIRED'
                    ELSE 'CANCELLED' END,updated_at=? WHERE d.id=? AND d.channel='PUSH'
                """, Timestamp.from(now), parent);
    }
}
