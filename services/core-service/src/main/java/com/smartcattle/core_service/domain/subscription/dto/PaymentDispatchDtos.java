package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.integration.payment.PayOsClient;
import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import java.util.UUID;

/** Shared dispatch data; neither persistence nor coordination owns this contract. */
public final class PaymentDispatchDtos {
    private PaymentDispatchDtos() { }

    public record Ticket(UUID farmId, UUID orderId, UUID token, String channel, boolean send,
                         String status, PayOsClient.CreateLink request, PayOsClient.PaymentLink link,
                         PayOsQueryClient.Observation observation) { }
}
