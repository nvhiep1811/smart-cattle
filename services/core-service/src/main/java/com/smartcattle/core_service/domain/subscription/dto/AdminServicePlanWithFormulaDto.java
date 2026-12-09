package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;

public record AdminServicePlanWithFormulaDto(
        @JsonUnwrapped AdminServicePlanDto catalog,
        @JsonInclude(JsonInclude.Include.ALWAYS) PlanFormula formula,
        long formulaRevision) {

    public AdminServicePlanWithFormulaDto {
        if (formula != null) {
            catalog = new AdminServicePlanDto(catalog.plan(), catalog.status(), catalog.version(),
                    catalog.policyState(), catalog.policyRevision(), catalog.policy(),
                    "ACTIVE".equals(catalog.status()), catalog.hasSubscriptionHistory());
        }
    }
}
