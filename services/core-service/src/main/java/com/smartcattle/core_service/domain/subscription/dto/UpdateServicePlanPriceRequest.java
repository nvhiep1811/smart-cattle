package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

public record UpdateServicePlanPriceRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotNull @DecimalMin("1") @Digits(integer = 17, fraction = 0) BigDecimal price) {
}
