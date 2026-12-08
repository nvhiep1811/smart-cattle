package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record PrepareSubscriptionOrderRequest(
        @NotNull UUID planId,
        @NotNull @PositiveOrZero Long expectedPlanVersion,
        @NotNull Operation operation,
        @Positive Integer herdSize) {
    public PrepareSubscriptionOrderRequest(UUID planId, Long expectedPlanVersion, Operation operation) {
        this(planId, expectedPlanVersion, operation, null);
    }

    public enum Operation { PURCHASE, RENEW, CHANGE }
}
