package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record UpdateServicePlanRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotNull @Valid CreateServicePlanRequest configuration) {
}
