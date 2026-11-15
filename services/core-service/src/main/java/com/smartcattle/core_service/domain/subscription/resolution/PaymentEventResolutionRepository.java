package com.smartcattle.core_service.domain.subscription.resolution;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Receipt;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Case;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
class PaymentEventResolutionRepository {
    private final JdbcTemplate jdbc;

    record Source(UUID farmId, UUID orderId, UUID eventId, long amount, String operation, String farmStatus,
            String orderStatus, boolean orderApplied, boolean identityValid, String eventState,
            UUID settlementId, UUID settlementEventId, String settlementStatus, String immutableSource) {
        boolean primary() { return eventId.equals(settlementEventId); }
    }
    record Recorded(String requestFingerprint, String sourceFingerprint, Receipt receipt) { }

    List<Case> queue(int limit, int offset) {
        return jdbc.query("""
                SELECT o.farm_id,o.id AS order_id,e.id,e.amount,e.state,s.status,a.version,a.state AS resolution_state,e.received_at
                FROM subscription_payment_events e JOIN subscription_orders o ON o.id=e.subscription_order_id
                LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id
                LEFT JOIN LATERAL (SELECT version,state FROM subscription_payment_event_resolution_actions x
                    WHERE x.payment_event_id=e.id ORDER BY version DESC LIMIT 1) a ON true
                WHERE e.provider_success AND e.provider_code='00' AND e.currency='VND'
                  AND e.provider_channel=o.provider_channel AND e.provider_order_code=o.provider_order_code
                  AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=e.payment_link_id)
                  AND NOT EXISTS(SELECT 1 FROM subscription_payment_resolutions p WHERE p.payment_event_id=e.id)
                  AND (a.state='REFUND_APPROVED' OR (a.state IS NULL AND (
                    (e.state IN ('REJECTED','REQUIRES_RECONCILIATION') AND (s.payment_event_id IS NULL OR s.payment_event_id<>e.id))
                    OR (o.operation<>'UPGRADE' AND s.payment_event_id=e.id AND s.status='REQUIRES_RECONCILIATION'))))
                ORDER BY e.received_at,e.id LIMIT ? OFFSET ?
                """,(r,n)->new Case(r.getObject("farm_id",UUID.class),r.getObject("order_id",UUID.class),r.getObject("id",UUID.class),
                    r.getLong("amount"),r.getString("state"),r.getString("status"),r.getLong("version"),
                    r.getString("resolution_state"),r.getTimestamp("received_at").toInstant()),limit,offset);
    }

    Source lockSource(UUID farm, UUID order, UUID event) {
        if (jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm).isEmpty()
                || jdbc.queryForList("SELECT id FROM subscription_orders WHERE id=? AND farm_id=? FOR UPDATE", UUID.class, order, farm).isEmpty()
                || jdbc.queryForList("SELECT id FROM subscription_payment_events WHERE id=? AND subscription_order_id=? FOR UPDATE",
                    UUID.class, event, order).isEmpty()) throw conflict();
        jdbc.queryForList("SELECT id FROM subscription_payment_settlements WHERE subscription_order_id=? AND farm_id=? FOR UPDATE",
                UUID.class, order, farm);
        return jdbc.queryForObject("""
                SELECT f.status AS farm_status,o.operation,o.status AS order_status,o.settlement_applied_at,
                    e.amount,e.state AS event_state,s.id AS settlement_id,s.payment_event_id,s.status AS settlement_status,
                    (e.provider_success AND e.provider_code='00' AND e.currency='VND' AND length(btrim(e.provider_reference))>0
                      AND e.provider_channel=o.provider_channel AND e.provider_order_code=o.provider_order_code
                      AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=e.payment_link_id)
                      AND o.provider_request->>'orderCode'=e.provider_order_code::text
                      AND o.provider_request->>'amount' IS NOT NULL) AS identity_valid,
                    jsonb_build_array(e.id,e.provider_channel,e.event_hash,e.provider_order_code,e.payment_link_id,
                      e.provider_reference,e.amount,e.currency,e.provider_code,e.provider_success,o.id,o.farm_id,
                      e.transaction_date_time,e.received_at,
                      o.operation,o.plan_id,o.offer::text,o.basis_subscription_id,o.basis_expires_at,
                      o.entitlement_policy_origin,o.entitlement_policy_snapshot::text,o.entitlement_policy_revision,
                      o.dispatch_token,o.provider_request::text,o.provider_link::text,
                      CASE WHEN s.payment_event_id=e.id THEN s.id END,
                      CASE WHEN s.payment_event_id=e.id THEN s.payment_event_id END,
                      CASE WHEN s.payment_event_id=e.id THEN s.expected_amount END,
                      CASE WHEN s.payment_event_id=e.id THEN s.paid_amount END,
                      CASE WHEN s.payment_event_id=e.id THEN s.currency END)::text AS immutable_source
                FROM subscription_orders o JOIN farms f ON f.id=o.farm_id
                JOIN subscription_payment_events e ON e.subscription_order_id=o.id AND e.id=?
                LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id AND s.farm_id=o.farm_id
                WHERE o.id=? AND o.farm_id=?
                """, (r,n) -> new Source(farm, order, event, r.getLong("amount"), r.getString("operation"),
                    r.getString("farm_status"), r.getString("order_status"), r.getTimestamp("settlement_applied_at")!=null,
                    r.getBoolean("identity_valid"),r.getString("event_state"),r.getObject("settlement_id",UUID.class),
                    r.getObject("payment_event_id",UUID.class),r.getString("settlement_status"),r.getString("immutable_source")), event,order,farm);
    }

    Optional<Recorded> replay(UUID farm, UUID actor, String key) {
        return jdbc.query("SELECT * FROM subscription_payment_event_resolution_actions WHERE farm_id=? AND actor_id=? AND idempotency_key=?",
                (r,n)->recorded(r),farm,actor,key).stream().findFirst();
    }

    Optional<Recorded> latest(UUID event) {
        return jdbc.query("SELECT * FROM subscription_payment_event_resolution_actions WHERE payment_event_id=? ORDER BY version DESC LIMIT 1",
                (r,n)->recorded(r),event).stream().findFirst();
    }

    boolean upgradeResolution(UUID event) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM subscription_payment_resolutions WHERE payment_event_id=?)",Boolean.class,event));
    }

    void approve(Source source) {
        if (source.primary()) {
            requireOne(jdbc.update("""
                    UPDATE subscription_payment_settlements SET status='REQUIRES_RECONCILIATION',
                        last_error='Manual refund approved; automatic application fenced'
                    WHERE id=? AND payment_event_id=? AND applied_at IS NULL
                      AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE','REQUIRES_RECONCILIATION')
                    """,source.settlementId(),source.eventId()));
        }
        // An additional transfer must not fence the original transfer's valid entitlement application.
        if (source.primary() || source.settlementId()==null) fence(source.orderId());
    }

    void finishRefund(Source source) {
        if (source.primary()) {
            requireOne(jdbc.update("""
                    UPDATE subscription_payment_settlements SET status='RESOLVED_WITHOUT_APPLICATION'
                    WHERE id=? AND payment_event_id=? AND status='REQUIRES_RECONCILIATION' AND applied_at IS NULL
                    """,source.settlementId(),source.eventId()));
        }
        // Never infer a paid/cancelled checkout from refunded partial transfers alone.
        jdbc.update("""
                UPDATE subscription_orders o SET status='PAYMENT_RESOLVED',checkout_resolved_at=COALESCE(checkout_resolved_at,clock_timestamp())
                WHERE o.id=? AND o.farm_id=? AND o.operation<>'UPGRADE' AND o.settlement_applied_at IS NULL
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                  AND (EXISTS(SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id
                    AND s.status='RESOLVED_WITHOUT_APPLICATION' AND s.applied_at IS NULL)
                    OR (NOT EXISTS(SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id)
                      AND o.provider_observation->>'status'='PAID'
                      AND o.provider_observation->'amountRemaining'='0'::jsonb
                      AND o.provider_observation->>'orderCode'=o.provider_order_code::text
                      AND o.provider_observation->'amount'=o.provider_request->'amount'
                      AND jsonb_typeof(o.provider_observation->'amountPaid')='number'
                      AND (o.provider_observation->>'amountPaid')::numeric >= (o.provider_request->>'amount')::numeric
                      AND (o.provider_observation->>'amountPaid')::numeric=(SELECT sum(e.amount) FROM subscription_payment_events e
                        WHERE e.subscription_order_id=o.id AND e.provider_success AND e.provider_code='00' AND e.currency='VND'
                          AND e.provider_channel=o.provider_channel AND e.provider_order_code=o.provider_order_code
                          AND e.payment_link_id=o.provider_observation->>'paymentLinkId')))
                  AND NOT EXISTS(SELECT 1 FROM subscription_payment_events e WHERE e.subscription_order_id=o.id
                    AND e.provider_success AND NOT EXISTS(SELECT 1 FROM subscription_payment_event_resolution_actions a
                      WHERE a.payment_event_id=e.id AND a.state='REFUND_RECORDED'))
                """,source.orderId(),source.farmId());
    }

    void fence(UUID order) {
        jdbc.update("""
                UPDATE subscription_payment_recovery SET state='COMPLETE',lease_token=NULL,lease_until=NULL,next_attempt_at=NULL,
                    version=version+1,updated_at=clock_timestamp() WHERE subscription_order_id=? AND state<>'COMPLETE'
                """,order);
    }

    Receipt append(Source source, UUID actor, String key, String requestFingerprint, String sourceFingerprint,
                   long version, String state, String evidence, String reason) {
        UUID id=UUID.randomUUID();
        Instant at=jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();
        jdbc.update("""
                INSERT INTO subscription_payment_event_resolution_actions(id,farm_id,order_id,payment_event_id,version,
                    state,amount_vnd,currency,actor_id,idempotency_key,request_fingerprint,source_fingerprint,
                    evidence_reference,reason,recorded_at) VALUES (?,?,?,?,?,?,?,'VND',?,?,?,?,?,?,?)
                """,id,source.farmId(),source.orderId(),source.eventId(),version,state,source.amount(),actor,key,
                    requestFingerprint,sourceFingerprint,evidence,reason,Timestamp.from(at));
        return new Receipt(id,source.farmId(),source.orderId(),source.eventId(),version,state,source.amount(),at);
    }

    private Recorded recorded(ResultSet r) throws SQLException {
        return new Recorded(r.getString("request_fingerprint"),r.getString("source_fingerprint"),new Receipt(
                r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),r.getObject("order_id",UUID.class),
                r.getObject("payment_event_id",UUID.class),r.getLong("version"),r.getString("state"),r.getLong("amount_vnd"),
                r.getTimestamp("recorded_at").toInstant()));
    }
    private static void requireOne(int count) { if(count!=1) throw conflict(); }
    static AppException conflict() { return new AppException(ErrorCode.CONFLICT,"Payment evidence or resolution changed; reload before deciding"); }
}
