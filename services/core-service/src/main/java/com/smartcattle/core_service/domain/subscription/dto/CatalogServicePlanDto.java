package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PeriodOfferDto;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPolicy;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing.PeriodSavings;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Public service plan catalog supporting both legacy formula offers and fixed monthly/yearly period offers. */
public record CatalogServicePlanDto(
        UUID id,
        String code,
        String name,
        BigDecimal price,
        String currency,
        Integer billingPeriodMonths,
        boolean defaultPlan,
        List<Object> features,
        long version,
        boolean purchasable,
        PlanFormula formula,
        int minCows,
        String pricingModel,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer tierRank,
        @JsonInclude(JsonInclude.Include.NON_NULL) FixedPlanPolicy fixedPolicy,
        List<PeriodOfferDto> billingPeriods,
        @JsonInclude(JsonInclude.Include.NON_NULL) PeriodSavings savings) {

    public CatalogServicePlanDto(UUID id, String code, String name, BigDecimal price, String currency,
            Integer billingPeriodMonths, boolean defaultPlan, List<Object> features, long version,
            boolean purchasable, PlanFormula formula, int minCows) {
        this(id, code, name, price, currency, billingPeriodMonths, defaultPlan, features, version,
                purchasable, formula, minCows, "LEGACY_FORMULA", null, null, List.of(), null);
    }
}
