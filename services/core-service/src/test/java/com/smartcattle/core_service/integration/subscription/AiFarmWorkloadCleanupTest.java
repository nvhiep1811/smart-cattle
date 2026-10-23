package com.smartcattle.core_service.integration.subscription;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiFarmWorkloadCleanupTest {
    @Test
    void redisFailureDoesNotSkipOwnedSchemaCleanup() {
        AtomicBoolean schemaDropped = new AtomicBoolean();
        assertThatThrownBy(() -> AiFarmWorkloadIntegrationTest.cleanupIndependently(
                () -> { throw new IllegalStateException("Redis test failure"); },
                () -> schemaDropped.set(true))).isInstanceOf(IllegalStateException.class);
        assertThat(schemaDropped).isTrue();
    }

    @Test
    void bothCleanupFailuresRemainVisible() {
        IllegalStateException first = new IllegalStateException("Redis test failure");
        IllegalStateException second = new IllegalStateException("Schema test failure");
        assertThatThrownBy(() -> AiFarmWorkloadIntegrationTest.cleanupIndependently(
                () -> { throw first; }, () -> { throw second; })).isSameAs(first)
                .satisfies(error -> assertThat(error.getSuppressed()).containsExactly(second));
    }

    @Test
    void successfulCleanupRunsBothActions() {
        AtomicBoolean redisCleaned = new AtomicBoolean();
        AtomicBoolean schemaDropped = new AtomicBoolean();
        AiFarmWorkloadIntegrationTest.cleanupIndependently(
                () -> redisCleaned.set(true), () -> schemaDropped.set(true));
        assertThat(redisCleaned).isTrue();
        assertThat(schemaDropped).isTrue();
    }
}
