package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

public record ChangeServicePlanStatusRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotBlank @Pattern(regexp = "ACTIVE|DISABLED") String status) {
}
