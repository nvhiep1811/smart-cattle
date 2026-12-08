package com.smartcattle.core_service.domain.subscription.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public record CreateServicePlanRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}") String code,
        @NotBlank @Size(max = 150) String name,
        @DecimalMin("1") @Digits(integer = 17, fraction = 0) BigDecimal price,
        @NotNull @Pattern(regexp = "VND") String currency,
        @Positive Integer billingPeriodMonths,
        @NotNull @Size(max = 100) List<@NotBlank @Size(max = 200) String> features,
        @NotNull @Size(max = 100) Map<@NotBlank @Pattern(regexp = "[a-z][a-zA-Z0-9_]{0,49}") String,
                @NotNull @PositiveOrZero Long> limits) {

    public CreateServicePlanRequest {
        if (currency == null) currency = "VND";
        if (features == null) features = List.of();
        if (limits == null) limits = Map.of();
    }
}
