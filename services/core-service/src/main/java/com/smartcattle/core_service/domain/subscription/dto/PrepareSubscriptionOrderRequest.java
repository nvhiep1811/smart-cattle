package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record PrepareSubscriptionOrderRequest(
        @NotNull UUID planId,
        @NotNull @PositiveOrZero Long expectedPlanVersion,
        @NotNull Operation operation) {
    public enum Operation { PURCHASE, RENEW, CHANGE, UPGRADE }
}
