package com.smartcattle.core_service.domain.subscription.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SubscriptionLifecycleDto(ActiveSubscriptionDto active, List<ScheduledChange> scheduledChanges,
        SubscriptionCancellationDto cancellation) {
    public record ScheduledChange(UUID id, UUID sourceOrderId, UUID planId, String planName,
            Instant effectiveAt, Instant expiresAt) { }
}
