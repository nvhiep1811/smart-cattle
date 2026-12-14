package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.FixedPlanConfigDto;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;

public record AdminServicePlanWithFormulaDto(
        @JsonUnwrapped AdminServicePlanDto catalog,
        @JsonInclude(JsonInclude.Include.ALWAYS) PlanFormula formula,
        long formulaRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) FixedPlanConfigDto fixedConfig) {

    public AdminServicePlanWithFormulaDto(AdminServicePlanDto catalog, PlanFormula formula, long formulaRevision) {
        this(catalog, formula, formulaRevision, null);
    }

    public AdminServicePlanWithFormulaDto {
        if (fixedConfig != null && "FIXED_PERIOD".equals(fixedConfig.pricingModel())) {
            boolean hasActivePaid = (fixedConfig.monthly() != null && "ACTIVE".equals(fixedConfig.monthly().status())
                    && fixedConfig.monthly().priceVnd() > 0)
                    || (fixedConfig.yearly() != null && "ACTIVE".equals(fixedConfig.yearly().status())
                    && fixedConfig.yearly().priceVnd() > 0);
            boolean purchasable = "ACTIVE".equals(catalog.status()) && !catalog.plan().defaultPlan() && hasActivePaid;
            catalog = new AdminServicePlanDto(catalog.plan(), catalog.status(), catalog.version(),
                    catalog.policyState(), catalog.policyRevision(), catalog.policy(),
                    purchasable, catalog.hasSubscriptionHistory());
        } else if (formula != null) {
            catalog = new AdminServicePlanDto(catalog.plan(), catalog.status(), catalog.version(),
                    catalog.policyState(), catalog.policyRevision(), catalog.policy(),
                    "ACTIVE".equals(catalog.status()), catalog.hasSubscriptionHistory());
        }
    }
}
