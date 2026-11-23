package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** The display name only: price, period, code and limits are untouched, so it is allowed on sold plans too. */
public record RenameServicePlanRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotBlank @Size(max = 150) String name) {
}
