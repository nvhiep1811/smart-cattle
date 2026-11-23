package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
class UpgradeCashSettlementRepository {
    private final JdbcTemplate jdbc;
    enum ReconciliationReason { BINDING,CONFIGURATION,TIME_UNPROVEN,TIMING,BASIS,CREDIT,FARM }
    record Evidence(UUID quoteId,UUID actorId,String channel,String rawTime,Instant receivedAt,Instant dispatchedAt) { }

    Optional<Evidence> evidence(PendingSettlement pending) {
        return jdbc.query("""
                SELECT q.id,o.actor_id,e.provider_channel,COALESCE(NULLIF(e.transaction_date_time,''),t.raw_time) AS transaction_date_time,
                       CASE WHEN NULLIF(e.transaction_date_time,'') IS NULL THEN COALESCE(t.received_at,e.received_at)
                            ELSE e.received_at END AS received_at,o.dispatched_at
                FROM subscription_payment_settlements s
                JOIN subscription_payment_events e ON e.id=s.payment_event_id AND e.subscription_order_id=s.subscription_order_id
                JOIN subscription_orders o ON o.id=s.subscription_order_id AND o.farm_id=s.farm_id
                JOIN subscription_upgrade_quotes q ON q.id=o.upgrade_quote_id AND q.farm_id=o.farm_id AND q.checkout_order_id=o.id
                LEFT JOIN subscription_upgrade_time_evidence t ON t.payment_event_id=e.id AND t.settlement_id=s.id AND t.order_id=o.id AND t.farm_id=s.farm_id
                WHERE s.id=? AND s.payment_event_id=? AND s.subscription_order_id=? AND s.farm_id=?
                  AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE') AND e.state='VERIFIED' AND e.provider_success=true
                  AND s.paid_amount=s.expected_amount AND s.paid_amount=e.amount AND s.paid_amount=o.payable_vnd
                  AND s.paid_amount>0 AND s.currency='VND' AND e.currency='VND'
                  AND e.provider_channel=o.provider_channel AND e.provider_order_code=o.provider_order_code
                  AND o.provider_request->>'amount'=s.expected_amount::text
                  AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=e.payment_link_id)
                  AND o.operation='UPGRADE' AND o.entitlement_policy_origin='EXPLICIT'
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                """,(row,n) -> new Evidence(row.getObject("id",UUID.class),row.getObject("actor_id",UUID.class),
                        row.getString("provider_channel"),row.getString("transaction_date_time"),
                        row.getTimestamp("received_at").toInstant(),row.getTimestamp("dispatched_at").toInstant()),
                pending.settlementId(),pending.eventId(),pending.orderId(),pending.farmId()).stream().findFirst();
    }

    void reconcile(UUID farm,UUID order,ReconciliationReason reason) {
        jdbc.update("""
                UPDATE subscription_upgrade_quotes q SET status='REQUIRES_RECONCILIATION',reconciliation_reason=?
                FROM subscription_orders o WHERE o.farm_id=? AND o.id=? AND o.operation='UPGRADE'
                  AND q.id=o.upgrade_quote_id AND q.farm_id=o.farm_id AND q.checkout_order_id=o.id AND q.status='CHECKOUT'
                """,reason.name(),farm,order);
    }
}
