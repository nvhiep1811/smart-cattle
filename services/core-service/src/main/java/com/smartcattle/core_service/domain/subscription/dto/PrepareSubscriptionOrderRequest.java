package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record PrepareSubscriptionOrderRequest(
        @NotNull UUID planId,
        @NotNull @PositiveOrZero Long expectedPlanVersion,
        @NotNull Operation operation,
        @Positive Integer herdSize,
        @Positive Integer billingPeriodMonths,
        @PositiveOrZero Long expectedPriceRevision) {
    public PrepareSubscriptionOrderRequest(UUID planId, Long expectedPlanVersion, Operation operation) {
        this(planId, expectedPlanVersion, operation, null, null, null);
    }

    public PrepareSubscriptionOrderRequest(UUID planId, Long expectedPlanVersion, Operation operation, Integer herdSize) {
        this(planId, expectedPlanVersion, operation, herdSize, null, null);
    }

    public enum Operation { PURCHASE, RENEW, CHANGE }
}
