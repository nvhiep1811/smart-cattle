package com.smartcattle.core_service.domain.subscription.service;

import java.time.Duration;

/** Attempt counts include abandoned leases, so crashes cannot bypass the automated budget. */
public record PaymentRecoveryPolicy(int maxAttempts, Duration initialBackoff, Duration maxBackoff) {
    public PaymentRecoveryPolicy {
        if (maxAttempts < 1 || maxAttempts > 100 || initialBackoff == null || maxBackoff == null
                || initialBackoff.compareTo(Duration.ofSeconds(1)) < 0
                || maxBackoff.compareTo(initialBackoff) < 0 || maxBackoff.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Invalid bounded payment retry policy");
        }
    }

    public boolean exhausted(int attempts) { return attempts >= maxAttempts; }

    public Duration delay(int attempt) {
        Duration delay = initialBackoff;
        for (int i = 1; i < attempt && delay.compareTo(maxBackoff) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(maxBackoff) > 0 ? maxBackoff : delay;
    }
}
