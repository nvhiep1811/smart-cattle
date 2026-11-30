package com.smartcattle.core_service.domain.subscription.dto;

import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;

public record SubscriptionOrderDto(UUID id, UUID farmId, long planVersion, Operation operation,
                                   ServicePlanDto offer, UUID basisSubscriptionId, Instant basisExpiresAt,
                                   String status, Instant createdAt, Instant expiresAt,
                                   PolicyState policyState, PolicySnapshot policySnapshot,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) Long payableVnd,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) UUID upgradeQuoteId,
                                   Instant checkoutResolvedAt,
                                   Instant settlementAppliedAt,
                                   String settlementStatus) {
    public SubscriptionOrderDto(UUID id, UUID farmId, long planVersion, Operation operation,
            ServicePlanDto offer, UUID basisSubscriptionId, Instant basisExpiresAt,
            String status, Instant createdAt, Instant expiresAt, PolicyState policyState, PolicySnapshot policySnapshot) {
        this(id,farmId,planVersion,operation,offer,basisSubscriptionId,basisExpiresAt,status,createdAt,expiresAt,
                policyState,policySnapshot,null,null,null,null,null);
    }

    public SubscriptionOrderDto(UUID id, UUID farmId, long planVersion, Operation operation,
            ServicePlanDto offer, UUID basisSubscriptionId, Instant basisExpiresAt,
            String status, Instant createdAt, Instant expiresAt, PolicyState policyState, PolicySnapshot policySnapshot,
            Long payableVnd, UUID upgradeQuoteId, Instant checkoutResolvedAt) {
        this(id,farmId,planVersion,operation,offer,basisSubscriptionId,basisExpiresAt,status,createdAt,expiresAt,
                policyState,policySnapshot,payableVnd,upgradeQuoteId,checkoutResolvedAt,null,null);
    }
}
