package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentCheckoutDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentCheckoutService {
    private final ObjectProvider<PaymentDispatchCoordinator> dispatchers;
    private final ObjectProvider<PaymentReconciliationCoordinator> reconcilers;
    private final PaymentDispatchService ledger;
    private final SubscriptionOrderService orders;
    private final PaymentSettlementService settlements;

    public PaymentCheckoutDto checkout(UUID farmId, UUID orderId) {
        PaymentDispatchCoordinator coordinator = dispatchers.getIfAvailable();
        if (coordinator == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "payOS is not enabled");
        return map(farmId, coordinator.dispatch(farmId, orderId));
    }

    public PaymentCheckoutDto reconcile(UUID farmId, UUID orderId) {
        PaymentReconciliationCoordinator coordinator = reconcilers.getIfAvailable();
        if (coordinator == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "payOS is not enabled");
        Ticket ticket = coordinator.reconcile(farmId, orderId);
        tryApplyPending(farmId, orderId);
        return map(farmId, ticket);
    }

    /**
     * The owner ends an open order instead of waiting for it to expire. Without payOS only a never-dispatched order can
     * end; a live link needs the provider to be asked and checked.
     */
    public SubscriptionOrderDto cancel(UUID farmId, UUID orderId) {
        PaymentReconciliationCoordinator coordinator = reconcilers.getIfAvailable();
        if (coordinator != null) {
            Ticket ticket = coordinator.cancel(farmId, orderId);
            if (ticket != null) tryApplyPending(farmId, orderId);
        } else if (ledger.beginCancellation(farmId, orderId) != null) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "payOS is not enabled");
        }
        return orders.get(farmId, orderId);
    }

    private void tryApplyPending(UUID farmId, UUID orderId) {
        settlements.findPendingEventId(farmId, orderId).ifPresent(eventId -> {
            try {
                settlements.apply(eventId);
            } catch (RuntimeException failure) {
                // Settlement stays durably queued for PaymentSettlementWorker retry.
                log.warn("Immediate payment settlement apply deferred for order {} ({})",
                        orderId, failure.getClass().getSimpleName());
            }
        });
    }

    private PaymentCheckoutDto map(UUID farmId, Ticket ticket) {
        CreateLink request = ticket.request();
        PaymentLink link = ticket.link();
        Observation observation = ticket.observation();
        SubscriptionOrderDto order = orders.get(farmId, ticket.orderId());
        return new PaymentCheckoutDto(ticket.orderId(), request == null ? 0 : request.amount(), "VND", ticket.status(),
                request == null ? null : request.expiresAt(), link == null ? null : link.checkoutUrl(),
                link == null ? null : link.qrCode(), observation == null ? null : observation.status(),
                order.settlementStatus(), order.settlementAppliedAt());
    }
}
