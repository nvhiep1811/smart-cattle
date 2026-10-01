package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import com.smartcattle.core_service.integration.payment.PayOsWebhook;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns verified provider events; it does not treat dispatch state as payment state. */
@Service
@RequiredArgsConstructor
public class PaymentSettlementService {
    private final PaymentSettlementRepository payments;
    private final SubscriptionEntitlementService entitlements;
    private final PaymentReceiptEmailPublisher receipts;

    @Transactional
    public PaymentSettlementDto accept(String channel, PayOsWebhook event) {
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}") || event == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var duplicate = payments.findDuplicate(channel, event);
        if (duplicate.isPresent()) {
            return existingOrConflict(duplicate.get(), event);
        }

        var binding = payments.findBinding(channel, event.orderCode());
        UUID orderId = binding.map(b -> b.orderId()).orElse(null);
        String state = "UNMATCHED";
        String reason = null;
        if (!event.success() || !"00".equals(event.providerCode())) {
            state = "REJECTED";
            reason = "Provider did not report a successful payment";
        } else if (binding.isPresent()) {
            var candidate = binding.get();
            if (event.amount() != candidate.expectedAmount()) {
                state = "REJECTED";
                reason = "Payment amount does not match the order";
            } else if (!"VND".equals(event.currency())) {
                state = "REJECTED";
                reason = "Payment currency is not supported";
            } else if (candidate.paymentLinkId() != null && !candidate.paymentLinkId().equals(event.paymentLinkId())) {
                state = "REJECTED";
                reason = "Payment link identity does not match the order";
            } else if (event.reference() == null || event.reference().isBlank()) {
                state = "REJECTED";
                reason = "Payment reference is missing";
            } else {
                state = "VERIFIED";
            }
        }
        UUID eventId = payments.insertEvent(channel, event, state, orderId, reason);
        if (eventId == null) {
            return payments.findDuplicate(channel, event)
                    .map(existing -> existingOrConflict(existing, event))
                    .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Payment event was concurrently recorded"));
        }
        UUID settlementId = null;
        if ("VERIFIED".equals(state)) settlementId = payments.insertSettlement(eventId, binding.orElseThrow(), event.amount());
        return new PaymentSettlementDto(eventId, settlementId, orderId, state);
    }

    private PaymentSettlementDto existingOrConflict(PaymentSettlementRepository.ExistingEvent existing,
                                                    PayOsWebhook event) {
        if (existing.orderCode() != event.orderCode() || existing.amount() != event.amount()
                || !Objects.equals(existing.currency(), event.currency())
                || !Objects.equals(existing.paymentLinkId(), event.paymentLinkId())
                || !Objects.equals(existing.reference(), event.reference())
                || !Objects.equals(existing.providerCode(), event.providerCode())
                || existing.providerSuccess() != event.success()) {
            throw new AppException(ErrorCode.CONFLICT, "Provider reference was reused with different payment data");
        }
        return existing.result();
    }

    @Transactional
    public PaymentSettlementDto acceptRecovery(String channel, PayOsQueryClient.Observation observation) {
        if (observation == null || !"PAID".equals(observation.status()) || observation.reference() == null
                || observation.reference().isBlank() || observation.amountPaid() != observation.amount()
                || observation.amountRemaining() != 0) {
            throw new AppException(ErrorCode.CONFLICT, "Provider recovery is not a fully settled payment");
        }
        return accept(channel, PayOsWebhook.recovered(observation.orderCode(), observation.amount(),
                observation.paymentLinkId(), observation.reference()));
    }

    @Transactional
    public PaymentSettlementDto apply(UUID eventId) {
        var pending = payments.lockForApply(eventId)
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Payment settlement was not found"));
        if ("APPLIED".equals(pending.status())) {
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "APPLIED");
        }
        if (!"VERIFIED_PENDING_APPLY".equals(pending.status()) && !"RETRYABLE".equals(pending.status())) {
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), pending.status());
        }
        entitlements.apply(pending);
        payments.markApplied(pending);
        receipts.publish(pending);
        return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "APPLIED");
    }

    @Transactional
    public void markRetryable(UUID eventId, String reason) {
        payments.lockForApply(eventId).ifPresent(pending -> payments.markRetryable(pending, reason));
    }
}
