package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentCheckoutDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PaymentCheckoutService {
    private final ObjectProvider<PaymentDispatchCoordinator> dispatchers;
    private final ObjectProvider<PaymentReconciliationCoordinator> reconcilers;

    public PaymentCheckoutDto checkout(UUID farmId, UUID orderId) {
        PaymentDispatchCoordinator coordinator = dispatchers.getIfAvailable();
        if (coordinator == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "payOS is not enabled");
        return map(coordinator.dispatch(farmId, orderId));
    }

    public PaymentCheckoutDto reconcile(UUID farmId, UUID orderId) {
        PaymentReconciliationCoordinator coordinator = reconcilers.getIfAvailable();
        if (coordinator == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "payOS is not enabled");
        return map(coordinator.reconcile(farmId, orderId));
    }

    private PaymentCheckoutDto map(Ticket ticket) {
        CreateLink request = ticket.request();
        PaymentLink link = ticket.link();
        Observation observation = ticket.observation();
        return new PaymentCheckoutDto(ticket.orderId(), request == null ? 0 : request.amount(), "VND", ticket.status(),
                request == null ? null : request.expiresAt(), link == null ? null : link.checkoutUrl(),
                link == null ? null : link.qrCode(), observation == null ? null : observation.status());
    }
}
