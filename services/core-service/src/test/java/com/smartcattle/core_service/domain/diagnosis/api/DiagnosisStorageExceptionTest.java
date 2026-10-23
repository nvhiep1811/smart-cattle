package com.smartcattle.core_service.domain.diagnosis.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DiagnosisStorageExceptionTest {
    @Test
    void onlyKnownFailuresMayReleaseAReservationSafely() {
        assertThat(new DiagnosisStorageException(DiagnosisStorageException.Reason.INVALID_INPUT)
            .safeToRelease()).isTrue();
        assertThat(new DiagnosisStorageException(DiagnosisStorageException.Reason.KNOWN_FAILURE)
            .safeToRelease()).isTrue();
        assertThat(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT)
            .safeToRelease()).isFalse();
        assertThat(new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN)
            .safeToRelease()).isFalse();
    }
}
