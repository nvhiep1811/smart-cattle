package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPolicy;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing.PeriodSavings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** Contracts for fixed monthly/yearly period pricing and shared operational caps. */
public final class FixedPlanDtos {
    private FixedPlanDtos() {}

    public record PeriodPriceDto(
            int billingPeriodMonths,
            long priceVnd,
            String currency,
            String status,
            long priceRevision) {}

    public record PeriodOfferDto(
            int billingPeriodMonths,
            long priceVnd,
            String currency,
            long priceRevision) {}

    public record FixedPlanConfigDto(
            String pricingModel,
            Integer tierRank,
            FixedPlanPolicy fixedPolicy,
            long fixedPolicyRevision,
            PeriodPriceDto monthly,
            PeriodPriceDto yearly,
            @JsonInclude(JsonInclude.Include.NON_NULL) PeriodSavings savings) {}

    public record PeriodInput(
            @NotNull @Min(0) @Max(999_999_999_999L) Long priceVnd,
            @NotBlank String status) {}

    public record UpdateFixedPricingRequest(
            @Min(0) long expectedRevision,
            @Min(0) @Max(32_767) Integer tierRank,
            Boolean switchToFixedModel,
            @Valid PeriodInput monthly,
            @Valid PeriodInput yearly,
            @NotNull @Valid FixedPlanPolicy policy) {}

    public record PreviewFixedPricingRequest(
            @Min(0) @Max(999_999_999_999L) Long monthlyPriceVnd,
            @Min(0) @Max(999_999_999_999L) Long yearlyPriceVnd,
            @NotNull @Valid FixedPlanPolicy policy) {}

    public record PreviewFixedPricingResponse(
            @JsonInclude(JsonInclude.Include.NON_NULL) PeriodSavings savings,
            FixedPlanPolicy policy,
            List<String> warnings) {}

    public record SharedCapsDto(
            int activeCattleCap,
            int farmsCap,
            int workerSeatsCap,
            int aiWindowHours,
            long revision) {}

    public record UpdateSharedCapsRequest(
            @Min(1) long expectedRevision,
            @Min(1) @Max(1_000_000) int activeCattleCap,
            @Min(1) @Max(10_000) int farmsCap,
            @Min(1) @Max(100_000) int workerSeatsCap,
            @Min(1) @Max(168) int aiWindowHours) {}
}
