package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;

import java.util.UUID;

/** Shared dispatch data; neither persistence nor coordination owns this contract. */
public final class PaymentDispatchDtos {
    private PaymentDispatchDtos() { }

    public record Ticket(UUID farmId, UUID orderId, UUID token, String channel, boolean send,
                         String status, CreateLink request, PaymentLink link,
                         Observation observation) { }
}
