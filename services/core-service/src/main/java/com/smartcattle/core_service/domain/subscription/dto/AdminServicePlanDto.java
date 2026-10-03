package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;

public record AdminServicePlanDto(ServicePlanDto plan, String status, long version, PolicyState policyState,
        long policyRevision, EntitlementPolicy policy, boolean purchasable) {
    public AdminServicePlanDto(ServicePlanDto plan, String status, long version) {
        this(plan, status, version, PolicyState.UNCONFIGURED, 0, null, false);
    }

    public AdminServicePlanDto withPolicy(EntitlementPolicy policy, long revision) {
        boolean offered = policy != null && "ACTIVE".equals(status) && !plan.defaultPlan()
                && "VND".equals(plan.currency()) && plan.price() != null && plan.price().signum() > 0
                && plan.price().stripTrailingZeros().scale() <= 0
                && plan.billingPeriodMonths() != null && plan.billingPeriodMonths() > 0;
        return new AdminServicePlanDto(plan, status, version,
                policy == null ? PolicyState.UNCONFIGURED : PolicyState.EXPLICIT, revision, policy, offered);
    }
}
