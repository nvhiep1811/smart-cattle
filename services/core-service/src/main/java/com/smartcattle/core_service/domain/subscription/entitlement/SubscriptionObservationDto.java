package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import java.time.Instant;
import java.util.List;

public record SubscriptionObservationDto(EnforcementMode mode, Instant processStartedAt, Instant collectedAt,
        Scope scope, List<SubscriptionCounter> subscriptionWouldDeny, List<AiUsageCounter> aiUsageWouldDeny) {
    public enum Scope { PROCESS_LOCAL }
    public record SubscriptionCounter(ErrorCode reason, String target, double count) {}
    public record AiUsageCounter(ErrorCode reason, String meter, double count) {}
}
