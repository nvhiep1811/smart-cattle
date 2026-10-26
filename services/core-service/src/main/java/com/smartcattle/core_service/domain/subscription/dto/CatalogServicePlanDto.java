package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;

/** Public response only; never used to deserialize historical payment offers. */
public record CatalogServicePlanDto(@JsonUnwrapped ServicePlanDto plan, PolicyState policyState,
        long policyRevision, EntitlementPolicy policy, boolean purchasable) {}
