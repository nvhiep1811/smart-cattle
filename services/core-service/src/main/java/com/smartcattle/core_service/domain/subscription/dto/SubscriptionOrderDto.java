package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;

public record SubscriptionOrderDto(UUID id, UUID farmId, long planVersion, Operation operation,
        ServicePlanDto offer, Instant basisExpiresAt, String status, Instant createdAt, Instant expiresAt,
        PolicyState policyState, PolicySnapshot policySnapshot, Instant checkoutResolvedAt, Instant settlementAppliedAt,
        String settlementStatus, UUID ownerUserId, Integer herdSize,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer billingPeriodMonths,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long quotedPriceRevision) {
    public SubscriptionOrderDto(UUID id, UUID farmId, long planVersion, Operation operation,
            ServicePlanDto offer, Instant basisExpiresAt, String status, Instant createdAt, Instant expiresAt,
            PolicyState policyState, PolicySnapshot policySnapshot, Instant checkoutResolvedAt, Instant settlementAppliedAt,
            String settlementStatus, UUID ownerUserId, Integer herdSize) {
        this(id, farmId, planVersion, operation, offer, basisExpiresAt, status, createdAt, expiresAt,
                policyState, policySnapshot, checkoutResolvedAt, settlementAppliedAt, settlementStatus,
                ownerUserId, herdSize, null, null);
    }
}
