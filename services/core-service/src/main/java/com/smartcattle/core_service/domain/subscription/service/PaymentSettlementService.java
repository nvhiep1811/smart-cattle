package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.spi.PaymentNotices;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns verified provider events; it does not treat dispatch state as payment state. */
@Service
@RequiredArgsConstructor
public class PaymentSettlementService {
    private final PaymentSettlementRepository payments;
    private final PaymentReceiptEmailPublisher receipts;
    private final OwnerPurchaseService ownerPurchases;
    private final PaymentNotices platformNotices;

    @Transactional
    public PaymentSettlementDto accept(String channel, VerifiedPaymentEvent event) {
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}") || event == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var duplicate = payments.findDuplicate(channel, event);
        if (duplicate.isPresent()) {
            return existingOrConflict(duplicate.get(), event);
        }

        var binding = payments.findBinding(channel, event.orderCode());
        if (binding.isPresent()) {
            // Event/order FKs must never be acquired ahead of FARM (unpaid closure uses FARM -> ORDER).
            payments.lockFarm(binding.get().farmId());
            binding = payments.findBinding(channel, event.orderCode());
        }
        UUID orderId = binding.map(b -> b.orderId()).orElse(null);
        String state = "UNMATCHED";
        String reason = null;
        if (!event.success()) {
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
        if ("VERIFIED".equals(state)) {
            settlementId = payments.insertSettlement(eventId, binding.orElseThrow(), event.amount());
            if (settlementId == null) {
                payments.additionalFunds(eventId);
                state = "REQUIRES_RECONCILIATION";
                platformNotices.paymentNeedsReview(eventId, binding.get().farmId(), event.amount(), event.currency());
            }
        } else if ("UNMATCHED".equals(state)) {
            // Money arrived for no known order: only an operator can place it.
            platformNotices.paymentNeedsReview(eventId, null, event.amount(), event.currency());
        }
        return new PaymentSettlementDto(eventId, settlementId, orderId, state);
    }

    private PaymentSettlementDto existingOrConflict(PaymentSettlementRepository.ExistingEvent existing,
                                                    VerifiedPaymentEvent event) {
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
    public PaymentSettlementDto apply(UUID eventId) {
        var pending = payments.lockForApply(eventId)
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Payment settlement was not found"));
        if ("APPLIED".equals(pending.status())) {
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "APPLIED");
        }
        if (!"VERIFIED_PENDING_APPLY".equals(pending.status()) && !"RETRYABLE".equals(pending.status())) {
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), pending.status());
        }
        if (!pending.farmActive()) {
            payments.requireReconciliation(pending);
            needsReview(pending);
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "REQUIRES_RECONCILIATION");
        }
        if (pending.operation() == null || pending.policySnapshot() == null
                || (pending.policySnapshot().policy().schemaVersion() != 3
                    && pending.policySnapshot().policy().schemaVersion() != 4)) {
            payments.requireReconciliation(pending, "Verified payment for a retired farm plan requires operator reconciliation");
            needsReview(pending);
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "REQUIRES_RECONCILIATION");
        }
        Optional<Instant> application = ownerPurchases.apply(pending);
        if (application.isEmpty()) {
            payments.requireReconciliation(pending, "Owner purchase evidence or coverage requires operator reconciliation");
            needsReview(pending);
            return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "REQUIRES_RECONCILIATION");
        }
        payments.markApplied(pending, application.orElseThrow());
        receipts.publish(pending);
        platformNotices.planApplied(pending.operation(), pending.settlementId(), pending.farmId(),
                pending.offer() == null ? null : pending.offer().name(), pending.paidAmount(), pending.currency());
        return new PaymentSettlementDto(pending.eventId(), pending.settlementId(), pending.orderId(), "APPLIED");
    }

    private void needsReview(PaymentSettlementRepository.PendingSettlement pending) {
        platformNotices.paymentNeedsReview(pending.eventId(), pending.farmId(), pending.paidAmount(), pending.currency());
    }

    @Transactional(readOnly = true)
    public Optional<UUID> findPendingEventId(UUID farmId, UUID orderId) {
        return payments.findPendingEventIdByOrder(farmId, orderId);
    }

    @Transactional
    public void markRetryable(UUID eventId, String reason) {
        payments.lockForApply(eventId).ifPresent(pending -> payments.markRetryable(pending, reason));
    }
}
