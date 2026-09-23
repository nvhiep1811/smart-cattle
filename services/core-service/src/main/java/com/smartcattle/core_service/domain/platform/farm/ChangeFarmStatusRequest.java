package com.smartcattle.core_service.domain.platform.farm;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record ChangeFarmStatusRequest(
        @NotNull @Pattern(regexp = "ACTIVE|SUSPENDED") String status,
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotBlank @Size(max = 500) String reason) { }
