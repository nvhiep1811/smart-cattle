package com.smartcattle.core_service.domain.subscription.dto;

import java.util.UUID;

public record PaymentSettlementDto(UUID eventId, UUID settlementId, UUID orderId, String state) {
}
