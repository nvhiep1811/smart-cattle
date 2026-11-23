package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Appends authenticated evidence, never rewrites the original provider event or a nonempty time. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
class UpgradeTimeEvidenceRepository {
    private final JdbcTemplate jdbc;
    record Candidate(UUID farmId,UUID quoteId,UUID orderId,UUID settlementId,UUID eventId,String channel,Instant dispatchedAt) { }

    Optional<Candidate> lock(PaymentSettlementDto original,VerifiedPaymentEvent incoming) {
        var farm=jdbc.query("""
                SELECT s.farm_id FROM subscription_payment_settlements s
                JOIN subscription_orders o ON o.id=s.subscription_order_id AND o.farm_id=s.farm_id
                JOIN subscription_payment_events e ON e.id=s.payment_event_id AND e.subscription_order_id=o.id
                WHERE s.id=? AND s.payment_event_id=? AND o.id=? AND o.operation='UPGRADE'
                  AND e.state='VERIFIED' AND NULLIF(e.transaction_date_time,'') IS NULL
                """,(row,n) -> row.getObject(1,UUID.class),original.settlementId(),original.eventId(),original.orderId()).stream().findFirst();
        if (farm.isEmpty()) return Optional.empty();
        // Do not take the event FK lock first: settlement/recovery already use farm -> order/event.
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm.get());
        return jdbc.query("""
                SELECT s.farm_id,q.id AS quote_id,o.id AS order_id,s.id AS settlement_id,e.id AS event_id,
                       e.provider_channel,o.dispatched_at
                FROM subscription_payment_settlements s
                JOIN subscription_payment_events e ON e.id=s.payment_event_id AND e.subscription_order_id=s.subscription_order_id
                JOIN subscription_orders o ON o.id=s.subscription_order_id AND o.farm_id=s.farm_id
                JOIN subscription_upgrade_quotes q ON q.id=o.upgrade_quote_id AND q.farm_id=o.farm_id AND q.checkout_order_id=o.id
                WHERE s.farm_id=? AND s.id=? AND e.id=? AND o.id=? AND o.operation='UPGRADE'
                  AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE','REQUIRES_RECONCILIATION')
                  AND e.state='VERIFIED' AND e.provider_success=true AND NULLIF(e.transaction_date_time,'') IS NULL
                  AND e.provider_order_code=? AND e.amount=? AND e.currency=? AND e.payment_link_id=?
                  AND e.provider_reference=? AND e.provider_code=? AND e.provider_success=?
                  AND o.dispatched_at IS NOT NULL AND e.provider_channel=o.provider_channel
                FOR UPDATE OF o,s,e,q
                """,(row,n) -> new Candidate(row.getObject("farm_id",UUID.class),row.getObject("quote_id",UUID.class),
                        row.getObject("order_id",UUID.class),row.getObject("settlement_id",UUID.class),row.getObject("event_id",UUID.class),
                        row.getString("provider_channel"),row.getTimestamp("dispatched_at").toInstant()),farm.get(),original.settlementId(),
                original.eventId(),original.orderId(),incoming.orderCode(),incoming.amount(),incoming.currency(),incoming.paymentLinkId(),
                incoming.reference(),incoming.providerCode(),incoming.success()).stream().findFirst();
    }

    Optional<Instant> observe(Candidate candidate,VerifiedPaymentEvent incoming) {
        jdbc.update("""
                INSERT INTO subscription_upgrade_time_observations(payment_event_id,settlement_id,order_id,farm_id,source_event_hash,raw_time)
                VALUES (?,?,?,?,?,?) ON CONFLICT(payment_event_id,source_event_hash) DO NOTHING
                """,candidate.eventId(),candidate.settlementId(),candidate.orderId(),candidate.farmId(),incoming.eventHash(),incoming.transactionDateTime());
        return jdbc.query("""
                SELECT received_at FROM subscription_upgrade_time_observations
                WHERE payment_event_id=? AND source_event_hash=? AND raw_time=? AND settlement_id=? AND order_id=? AND farm_id=?
                """,(row,n) -> row.getTimestamp(1).toInstant(),candidate.eventId(),incoming.eventHash(),incoming.transactionDateTime(),
                candidate.settlementId(),candidate.orderId(),candidate.farmId()).stream().findFirst();
    }

    Optional<Instant> append(Candidate candidate,VerifiedPaymentEvent incoming,Instant receivedAt) {
        return jdbc.query("""
                INSERT INTO subscription_upgrade_time_evidence(payment_event_id,settlement_id,order_id,farm_id,source_event_hash,raw_time,received_at)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT(payment_event_id) DO NOTHING RETURNING received_at
                """,(row,n) -> row.getTimestamp(1).toInstant(),candidate.eventId(),candidate.settlementId(),candidate.orderId(),
                candidate.farmId(),incoming.eventHash(),incoming.transactionDateTime(),Timestamp.from(receivedAt)).stream().findFirst();
    }

    void resumeTimeUnproven(Candidate candidate) {
        int moved=jdbc.update("""
                UPDATE subscription_upgrade_quotes q SET status='CHECKOUT',reconciliation_reason=NULL
                FROM subscription_payment_settlements s,farms f
                WHERE q.id=? AND q.farm_id=? AND q.checkout_order_id=? AND q.status='REQUIRES_RECONCILIATION'
                  AND q.reconciliation_reason='TIME_UNPROVEN' AND f.id=q.farm_id AND f.status IN ('ACTIVE','PENDING_ACTIVATION')
                  AND s.id=? AND s.payment_event_id=? AND s.subscription_order_id=q.checkout_order_id AND s.farm_id=q.farm_id
                  AND s.status='REQUIRES_RECONCILIATION'
                  -- Preserve the signed evidence, but don't reopen an obligation the Owner has chosen to resolve.
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_resolutions r
                    WHERE r.order_id=s.subscription_order_id AND r.farm_id=s.farm_id)
                """,candidate.quoteId(),candidate.farmId(),candidate.orderId(),candidate.settlementId(),candidate.eventId());
        if (moved==0) return;
        if (jdbc.update("""
                UPDATE subscription_payment_settlements SET status='VERIFIED_PENDING_APPLY',last_error=NULL
                WHERE id=? AND farm_id=? AND payment_event_id=? AND status='REQUIRES_RECONCILIATION'
                """,candidate.settlementId(),candidate.farmId(),candidate.eventId())!=1) {
            throw new IllegalStateException("Supplemental payment proof lost its settlement binding");
        }
        // A fresh signed fact may resume this one parked obligation once. Fence old claims; retain lifetime attempts.
        jdbc.update("""
                UPDATE subscription_payment_recovery SET state='READY',attempt_count=0,next_attempt_at=clock_timestamp(),
                    lease_token=NULL,lease_until=NULL,last_error=NULL,version=version+1,updated_at=clock_timestamp()
                WHERE subscription_order_id=? AND kind='SETTLEMENT'
                """,candidate.orderId());
    }
}
