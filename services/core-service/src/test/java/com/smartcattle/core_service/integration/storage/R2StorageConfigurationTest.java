package com.smartcattle.core_service.integration.storage;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class R2StorageConfigurationTest {
    @Test
    void storageCallsHaveAnOverallTimeoutShorterThanTheDiagnosisUploadLease() {
        ClientOverrideConfiguration limits = R2StorageConfiguration.storageOperationLimits();

        assertThat(limits.apiCallTimeout()).contains(Duration.ofMinutes(2));
        assertThat(limits.apiCallAttemptTimeout()).contains(Duration.ofSeconds(45));
        assertThat(limits.apiCallTimeout().orElseThrow()).isLessThan(Duration.ofMinutes(5));
    }
}
