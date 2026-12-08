package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public final class PlanFormulaRequests {
    private static final String REQUIRED = "This field is required";
    private static final String NON_NEGATIVE = "Must be zero or greater";
    private static final String POSITIVE = "Must be greater than zero";
    private static final String MAX_ALLOWANCE = "9223372036854775807";
    private static final String ALLOWANCE_RANGE = "Must be within the supported allowance range";

    private PlanFormulaRequests() {}

    public record Update(
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Long expectedRevision,
            @NotNull(message = REQUIRED) @Valid Formula formula) {}

    public record Preview(
            @NotNull(message = REQUIRED) @Valid Formula formula,
            @NotNull(message = REQUIRED) @Positive(message = POSITIVE) Integer cows) {}

    public record Formula(
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Long baseFeeVnd,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Long perCowVnd,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Integer freeCows,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Integer staffBase,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE) Integer staffPerStep,
            @NotNull(message = REQUIRED) @Positive(message = POSITIVE) Integer farms,
            @NotNull(message = REQUIRED) Boolean scanOn,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE)
            @DecimalMax(value = MAX_ALLOWANCE, message = ALLOWANCE_RANGE) Double scanBase,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE)
            @DecimalMax(value = MAX_ALLOWANCE, message = ALLOWANCE_RANGE) Double scanPerCow,
            @NotNull(message = REQUIRED) Boolean botOn,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE)
            @DecimalMax(value = MAX_ALLOWANCE, message = ALLOWANCE_RANGE) Double botBase,
            @NotNull(message = REQUIRED) @PositiveOrZero(message = NON_NEGATIVE)
            @DecimalMax(value = MAX_ALLOWANCE, message = ALLOWANCE_RANGE) Double botPerCow,
            @NotNull(message = REQUIRED) Boolean fcrReport,
            @NotNull(message = REQUIRED) Boolean lotProfit,
            @NotNull(message = REQUIRED) @Positive(message = POSITIVE) Integer stepCows) {

        public PlanFormula toFormula() {
            return new PlanFormula(baseFeeVnd, perCowVnd, freeCows, staffBase, staffPerStep, farms,
                    scanOn, scanBase, scanPerCow, botOn, botBase, botPerCow, fcrReport, lotProfit, stepCows);
        }
    }
}
