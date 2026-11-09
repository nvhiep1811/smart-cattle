package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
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
                SELECT o.id,o.farm_id,o.provider_order_code,o.provider_request->>'amount' AS expected_amount,
                       o.provider_link->>'paymentLinkId' AS payment_link_id,o.plan_id,o.operation,
                       o.offer::text AS offer,o.basis_subscription_id,o.basis_expires_at
                FROM subscription_orders o
                WHERE o.provider_channel=? AND o.provider_order_code=?
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                """, (rs, row) -> binding(rs), channel, orderCode).stream().findFirst();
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
                VALUES (?,?,?,?,'VERIFIED_PENDING_APPLY',?,?,?,?)
                ON CONFLICT (subscription_order_id) DO NOTHING
                """, id, binding.orderId(), eventId, binding.farmId(), binding.expectedAmount(), paidAmount,
                "VND", Timestamp.from(Instant.now()));
        return jdbc.queryForObject("SELECT id FROM subscription_payment_settlements WHERE subscription_order_id=?", UUID.class,
                binding.orderId());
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
                       e.payment_link_id,e.provider_reference,o.operation,o.plan_id,o.offer::text AS offer,
                       o.basis_subscription_id,o.basis_expires_at,o.entitlement_policy_origin,
                       o.entitlement_policy_snapshot,o.entitlement_policy_revision
                FROM subscription_payment_settlements s
                JOIN subscription_payment_events e ON e.id=s.payment_event_id
                JOIN subscription_orders o ON o.id=s.subscription_order_id
                WHERE s.payment_event_id=? AND s.farm_id=? AND o.farm_id=s.farm_id
                FOR UPDATE OF s,e,o
                """, (rs, row) -> pending(rs), eventId, farm.get()).stream().findFirst();
    }

    public void markApplied(PendingSettlement settlement) {
        Timestamp appliedAt = Timestamp.from(Instant.now());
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
        jdbc.update("""
                UPDATE subscription_payment_settlements
                SET status='REQUIRES_RECONCILIATION',attempt_count=attempt_count+1,
                    last_error='Farm is suspended or closed; operator reconciliation is required',last_attempt_at=CURRENT_TIMESTAMP
                WHERE id=? AND status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """, settlement.settlementId());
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
                rs.getLong("provider_order_code"), Long.parseLong(rs.getString("expected_amount")),
                rs.getString("payment_link_id"), rs.getObject("plan_id", UUID.class),
                Operation.valueOf(rs.getString("operation")), decodeOffer(rs.getString("offer")),
                rs.getObject("basis_subscription_id", UUID.class), instant(rs, "basis_expires_at"));
    }

    private PendingSettlement pending(ResultSet rs) throws SQLException {
        return new PendingSettlement(rs.getObject("settlement_id", UUID.class), rs.getObject("subscription_order_id", UUID.class),
                rs.getObject("payment_event_id", UUID.class), rs.getObject("farm_id", UUID.class), rs.getString("status"),
                rs.getLong("expected_amount"), rs.getLong("paid_amount"), rs.getString("currency"), rs.getString("state"),
                rs.getString("provider_channel"), rs.getLong("provider_order_code"), rs.getString("payment_link_id"),
                rs.getString("provider_reference"), Operation.valueOf(rs.getString("operation")),
                rs.getObject("plan_id", UUID.class), decodeOffer(rs.getString("offer")),
                rs.getObject("basis_subscription_id", UUID.class), instant(rs, "basis_expires_at"),
                PolicyState.valueOf(rs.getString("entitlement_policy_origin")),
                rs.getString("entitlement_policy_snapshot") == null ? null
                    : new PolicySnapshot(rs.getObject("plan_id", UUID.class), rs.getLong("entitlement_policy_revision"),
                        policies.decode(rs.getString("entitlement_policy_snapshot"))));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private ServicePlanDto decodeOffer(String value) throws SQLException {
        try { return json.readValue(value, ServicePlanDto.class); }
        catch (JsonProcessingException failure) { throw new SQLException("Invalid payment offer snapshot", failure); }
    }

    public record Binding(UUID orderId, UUID farmId, long providerOrderCode, long expectedAmount, String paymentLinkId,
                          UUID planId, Operation operation, ServicePlanDto offer, UUID basisSubscriptionId,
                          Instant basisExpiresAt) { }

    public record ExistingEvent(PaymentSettlementDto result, long orderCode, long amount, String currency,
                                String paymentLinkId, String reference, String providerCode, boolean providerSuccess) { }

    public record PendingSettlement(UUID settlementId, UUID orderId, UUID eventId, UUID farmId, String status,
                                    long expectedAmount, long paidAmount, String currency, String eventState,
                                    String providerChannel, long providerOrderCode, String paymentLinkId,
                                    String providerReference, Operation operation, UUID planId, ServicePlanDto offer,
                                    UUID basisSubscriptionId, Instant basisExpiresAt,
                                    PolicyState policyState, PolicySnapshot policySnapshot) { }
}
