package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.EventException;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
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

@Repository
@RequiredArgsConstructor
public class PaymentSettlementRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EntitlementPolicyCodec policies;

    public Optional<ExistingEvent> findDuplicate(String channel, VerifiedPaymentEvent event) {
        return jdbc.query("""
                SELECT e.id,e.subscription_order_id,e.state,s.id AS settlement_id,e.provider_order_code,
                       e.amount,e.currency,e.payment_link_id,e.provider_reference,e.provider_code,
                       e.provider_success
                FROM subscription_payment_events e
                LEFT JOIN subscription_payment_settlements s ON s.payment_event_id=e.id
                WHERE e.provider_channel=? AND (e.event_hash=? OR e.provider_reference=?)
                ORDER BY e.received_at
                LIMIT 1
                """, (rs, row) -> existing(rs), channel, event.eventHash(), event.reference()).stream().findFirst();
    }

    public Optional<Binding> findBinding(String channel, long orderCode) {
        return jdbc.query("""
                SELECT o.id,o.farm_id,o.provider_request->>'amount' AS expected_amount,
                       o.provider_link->>'paymentLinkId' AS payment_link_id
                FROM subscription_orders o
                WHERE o.provider_channel=? AND o.provider_order_code=?
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED','PAYMENT_RESOLVED')
                """, (rs, row) -> binding(rs), channel, orderCode).stream().findFirst();
    }

    public void lockFarm(UUID farm) { jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm); }

    /** Caller holds FARM -> ORDER; a parked financial decision is never a blanket scanner opt-in. */
    public boolean resumeOrdinaryReconciliation(UUID event) {
        return jdbc.update("""
                UPDATE subscription_payment_settlements s SET status=CASE WHEN s.status='REQUIRES_RECONCILIATION'
                    THEN 'RETRYABLE' ELSE s.status END,last_error=NULL
                FROM subscription_orders o,subscription_payment_events e,farms f
                WHERE s.payment_event_id=? AND o.id=s.subscription_order_id AND o.farm_id=s.farm_id AND f.id=s.farm_id
                  AND e.id=s.payment_event_id AND e.subscription_order_id=o.id AND e.state='VERIFIED'
                  AND e.provider_success AND e.provider_code='00' AND e.currency='VND' AND s.currency='VND'
                  AND e.amount=s.paid_amount AND s.paid_amount=s.expected_amount
                  AND o.provider_request->>'amount'=s.expected_amount::text
                  AND e.provider_channel=o.provider_channel AND e.provider_order_code=o.provider_order_code
                  AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=e.payment_link_id)
                  AND length(btrim(e.provider_reference))>0 AND s.applied_at IS NULL AND o.settlement_applied_at IS NULL
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                  AND o.operation IN ('PURCHASE','RENEW','CHANGE') AND o.owner_user_id=o.actor_id
                  AND (
                      (o.herd_size IS NOT NULL AND o.entitlement_policy_snapshot->>'schemaVersion'='3')
                      OR (o.herd_size IS NULL AND o.billing_period_months IN (1, 12)
                          AND o.entitlement_policy_snapshot->>'schemaVersion'='4')
                  ) AND f.status='ACTIVE'
                  AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE','REQUIRES_RECONCILIATION')
                  AND NOT EXISTS(SELECT 1 FROM subscription_payment_event_resolution_actions a WHERE a.payment_event_id=e.id)
                  AND NOT EXISTS(SELECT 1 FROM subscription_payment_resolutions p WHERE p.payment_event_id=e.id)
                """,event)==1;
    }

    public void additionalFunds(UUID event) {
        jdbc.update("""
                UPDATE subscription_payment_events SET state='REQUIRES_RECONCILIATION',
                    rejection_reason='Additional verified transfer requires operator reconciliation'
                WHERE id=? AND state='VERIFIED'
                """,event);
    }

    public List<EventException> reconciliationEvents(int limit,int offset) {
        return jdbc.query("""
                SELECT e.id AS event_id,o.id AS order_id,o.farm_id,e.amount,e.currency,e.provider_channel,
                    e.provider_reference,e.rejection_reason,e.received_at
                FROM subscription_payment_events e JOIN subscription_orders o ON o.id=e.subscription_order_id
                WHERE e.state='REQUIRES_RECONCILIATION' ORDER BY e.received_at,e.id LIMIT ? OFFSET ?
                """,(row,n) -> new EventException(row.getObject("event_id",UUID.class),row.getObject("order_id",UUID.class),
                row.getObject("farm_id",UUID.class),row.getLong("amount"),row.getString("currency"),row.getString("provider_channel"),
                row.getString("provider_reference"),row.getString("rejection_reason"),row.getTimestamp("received_at").toInstant()),limit,offset);
    }

    public UUID insertEvent(String channel, VerifiedPaymentEvent event, String state, UUID orderId, String reason) {
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                    payment_link_id,provider_reference,amount,currency,provider_code,provider_success,
                    transaction_date_time,received_at,state,subscription_order_id,rejection_reason)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT DO NOTHING
                """, id, channel, event.eventHash(), event.orderCode(), event.paymentLinkId(), event.reference(),
                event.amount(), event.currency(), event.providerCode(), event.success(), event.transactionDateTime(),
                Timestamp.from(Instant.now()), state, orderId, reason);
        return inserted == 1 ? id : null;
    }

    public UUID insertSettlement(UUID eventId, Binding binding, long paidAmount) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,
                    status,expected_amount,paid_amount,currency,created_at)
                SELECT ?,?,?,?,'VERIFIED_PENDING_APPLY',?,?,?,?
                WHERE EXISTS(SELECT 1 FROM subscription_orders WHERE id=? AND farm_id=?
                    AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED'))
                ON CONFLICT (subscription_order_id) DO NOTHING
                """, id, binding.orderId(), eventId, binding.farmId(), binding.expectedAmount(), paidAmount,
                "VND", Timestamp.from(Instant.now()),binding.orderId(),binding.farmId());
        return jdbc.query("SELECT id FROM subscription_payment_settlements WHERE subscription_order_id=? AND payment_event_id=?",
                (row,n) -> row.getObject(1,UUID.class),binding.orderId(),eventId).stream().findFirst().orElse(null);
    }

    public Optional<UUID> findPendingEventIdByOrder(UUID farmId, UUID orderId) {
        return jdbc.query("""
                SELECT payment_event_id FROM subscription_payment_settlements
                WHERE farm_id=? AND subscription_order_id=? AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """, (rs, row) -> rs.getObject(1, UUID.class), farmId, orderId).stream().findFirst();
    }

    public Optional<PendingSettlement> lockForApply(UUID eventId) {
        // Reconciliation and subscription commands take farm -> order locks.
        // Resolve only the identity first; state/offer are read again under locks.
        var farm = jdbc.query("SELECT farm_id FROM subscription_payment_settlements WHERE payment_event_id=?",
                (rs, row) -> rs.getObject("farm_id", UUID.class), eventId).stream().findFirst();
        if (farm.isEmpty()) return Optional.empty();
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm.get());
        return jdbc.query("""
                SELECT s.id AS settlement_id,s.subscription_order_id,s.payment_event_id,s.farm_id,s.status,
                       s.expected_amount,s.paid_amount,s.currency,e.state,e.provider_channel,e.provider_order_code,
                       e.payment_link_id,e.provider_reference,o.plan_id,o.offer::text AS offer,
                       CASE WHEN o.operation IN ('PURCHASE','RENEW','CHANGE') THEN o.operation END AS operation,
                       o.basis_expires_at,o.entitlement_policy_origin,
                       CASE WHEN o.owner_user_id=o.actor_id AND (
                              (o.herd_size IS NOT NULL AND o.entitlement_policy_snapshot->>'schemaVersion'='3')
                              OR (o.herd_size IS NULL AND o.billing_period_months IN (1, 12)
                                  AND o.entitlement_policy_snapshot->>'schemaVersion'='4')
                          )
                          THEN o.entitlement_policy_snapshot END AS entitlement_policy_snapshot,
                       o.entitlement_policy_revision,f.status='ACTIVE' AS farm_active
                FROM subscription_payment_settlements s
                JOIN subscription_payment_events e ON e.id=s.payment_event_id
                JOIN subscription_orders o ON o.id=s.subscription_order_id
                JOIN farms f ON f.id=s.farm_id
                WHERE s.payment_event_id=? AND s.farm_id=? AND o.farm_id=s.farm_id
                FOR UPDATE OF s,e,o
                """, (rs, row) -> pending(rs), eventId, farm.get()).stream().findFirst();
    }

    public record OwnerPurchase(UUID owner, Integer herdSize, Integer billingPeriodMonths) {}

    /** Reads metadata from the order already locked by lockForApply. */
    public Optional<OwnerPurchase> lockedOwnerPurchase(UUID farm, UUID order) {
        return jdbc.query("""
                SELECT owner_user_id,herd_size,billing_period_months FROM subscription_orders
                WHERE farm_id=? AND id=? AND owner_user_id=actor_id
                  AND (herd_size IS NOT NULL OR billing_period_months IN (1, 12))
                """, (rs, row) -> new OwnerPurchase(rs.getObject(1, UUID.class),
                        rs.getObject(2, Integer.class), rs.getObject(3, Integer.class)), farm, order)
                .stream().findFirst();
    }

    public void markApplied(PendingSettlement settlement,Instant applicationTime) {
        Timestamp appliedAt = Timestamp.from(applicationTime);
        int updated = jdbc.update("""
                UPDATE subscription_payment_settlements s
                SET status='APPLIED',applied_at=?,attempt_count=s.attempt_count+1,last_error=NULL,
                    country_code_at_apply=f.country_code,province_code_at_apply=f.province_code
                FROM farms f
                WHERE s.id=? AND s.farm_id=f.id AND s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """, appliedAt, settlement.settlementId());
        if (updated == 1) {
            jdbc.update("UPDATE subscription_payment_events SET state='APPLIED',processed_at=? WHERE id=? AND state='VERIFIED'",
                    appliedAt, settlement.eventId());
            // Payment application resolves the purchase lock, not the provider dispatch state.
            // Keep this in the same transaction as entitlement, settlement and receipt publication.
            jdbc.update("UPDATE subscription_orders SET settlement_applied_at=? WHERE id=?",
                    appliedAt, settlement.orderId());
        }
    }

    public void markRetryable(PendingSettlement settlement, String reason) {
        jdbc.update("""
                UPDATE subscription_payment_settlements
                SET status='RETRYABLE',attempt_count=attempt_count+1,last_error=?,last_attempt_at=CURRENT_TIMESTAMP
                WHERE id=? AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """, reason, settlement.settlementId());
    }

    public void requireReconciliation(PendingSettlement settlement) {
        requireReconciliation(settlement,"Farm is suspended or closed; operator reconciliation is required");
    }

    public void requireReconciliation(PendingSettlement settlement,String reason) {
        jdbc.update("""
                UPDATE subscription_payment_settlements
                SET status='REQUIRES_RECONCILIATION',attempt_count=attempt_count+1,
                    last_error=?,last_attempt_at=CURRENT_TIMESTAMP
                WHERE id=? AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """, reason,settlement.settlementId());
    }

    private PaymentSettlementDto result(ResultSet rs) throws SQLException {
        return new PaymentSettlementDto(rs.getObject("id", UUID.class), rs.getObject("settlement_id", UUID.class),
                rs.getObject("subscription_order_id", UUID.class), rs.getString("state"));
    }

    private ExistingEvent existing(ResultSet rs) throws SQLException {
        return new ExistingEvent(result(rs), rs.getLong("provider_order_code"), rs.getLong("amount"),
                rs.getString("currency"), rs.getString("payment_link_id"), rs.getString("provider_reference"),
                rs.getString("provider_code"), rs.getBoolean("provider_success"));
    }

    private Binding binding(ResultSet rs) throws SQLException {
        return new Binding(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                Long.parseLong(rs.getString("expected_amount")), rs.getString("payment_link_id"));
    }

    private PendingSettlement pending(ResultSet rs) throws SQLException {
        String operation = rs.getString("operation");
        return new PendingSettlement(rs.getObject("settlement_id", UUID.class), rs.getObject("subscription_order_id", UUID.class),
                rs.getObject("payment_event_id", UUID.class), rs.getObject("farm_id", UUID.class), rs.getString("status"),
                rs.getLong("expected_amount"), rs.getLong("paid_amount"), rs.getString("currency"), rs.getString("state"),
                rs.getString("provider_channel"), rs.getLong("provider_order_code"), rs.getString("payment_link_id"),
                rs.getString("provider_reference"), operation == null ? null : Operation.valueOf(operation),
                rs.getObject("plan_id", UUID.class), decodeOffer(rs.getString("offer")),
                instant(rs, "basis_expires_at"),
                PolicyState.valueOf(rs.getString("entitlement_policy_origin")),
                rs.getString("entitlement_policy_snapshot") == null ? null
                    : new PolicySnapshot(rs.getObject("plan_id", UUID.class), rs.getLong("entitlement_policy_revision"),
                        policies.decode(rs.getString("entitlement_policy_snapshot"))), rs.getBoolean("farm_active"));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private ServicePlanDto decodeOffer(String value) throws SQLException {
        try { return json.readValue(value, ServicePlanDto.class); }
        catch (JsonProcessingException failure) { throw new SQLException("Invalid payment offer snapshot", failure); }
    }

    public record Binding(UUID orderId, UUID farmId, long expectedAmount, String paymentLinkId) { }

    public record ExistingEvent(PaymentSettlementDto result, long orderCode, long amount, String currency,
                                String paymentLinkId, String reference, String providerCode, boolean providerSuccess) { }

    public record PendingSettlement(UUID settlementId, UUID orderId, UUID eventId, UUID farmId, String status,
                                    long expectedAmount, long paidAmount, String currency, String eventState,
                                    String providerChannel, long providerOrderCode, String paymentLinkId,
                                    String providerReference, Operation operation, UUID planId, ServicePlanDto offer,
                                    Instant basisExpiresAt, PolicyState policyState, PolicySnapshot policySnapshot,
                                    boolean farmActive) { }
}
