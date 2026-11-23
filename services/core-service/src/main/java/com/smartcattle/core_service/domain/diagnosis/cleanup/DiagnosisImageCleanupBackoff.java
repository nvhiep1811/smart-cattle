package com.smartcattle.core_service.domain.diagnosis.cleanup;

import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public final class DiagnosisImageCleanupBackoff {
    private static final Duration MAX_DELAY = Duration.ofHours(1);

    public Duration delayAfterFailure(int previousAttemptCount) {
        if (previousAttemptCount < 0) {
            throw new IllegalArgumentException("Attempt count cannot be negative");
        }
        return switch (previousAttemptCount) {
            case 0 -> Duration.ofSeconds(30);
            case 1 -> Duration.ofMinutes(1);
            case 2 -> Duration.ofMinutes(2);
            case 3 -> Duration.ofMinutes(4);
            case 4 -> Duration.ofMinutes(8);
            case 5 -> Duration.ofMinutes(16);
            case 6 -> Duration.ofMinutes(32);
            default -> MAX_DELAY;
        };
    }
}
