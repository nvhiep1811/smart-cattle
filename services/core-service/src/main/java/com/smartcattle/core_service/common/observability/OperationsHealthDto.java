package com.smartcattle.core_service.common.observability;

import java.time.Instant;
import java.util.List;

public record OperationsHealthDto(Instant collectedAt, List<Queue> queues) {
    public record Queue(String name, boolean enabled, long pending, long due, long retryingOrFailed,
                        Long oldestPendingAgeSeconds, Instant lastSuccessAt) {}
}
