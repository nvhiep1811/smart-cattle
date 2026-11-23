package com.smartcattle.core_service.domain.diagnosis.cleanup;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiagnosisImageCleanupBackoffTest {
    private final DiagnosisImageCleanupBackoff backoff = new DiagnosisImageCleanupBackoff();

    @Test
    void usesExponentialRetryDelaysAndCapsAtOneHour() {
        assertThat(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8).stream()
            .map(failures -> backoff.delayAfterFailure(failures)))
            .containsExactly(Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(2),
                Duration.ofMinutes(4), Duration.ofMinutes(8), Duration.ofMinutes(16),
                Duration.ofMinutes(32), Duration.ofHours(1), Duration.ofHours(1));
    }

    @Test
    void rejectsNegativeAttemptCount() {
        assertThatThrownBy(() -> backoff.delayAfterFailure(-1))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
