package com.smartcattle.core_service.domain.subscription.dto;

import java.time.Instant;
import java.util.UUID;

public record SubscriptionCancellationDto(UUID id, UUID subscriptionId, Instant effectiveAt,
        Instant requestedAt, String status, Instant resolvedAt, String resolution) { }
