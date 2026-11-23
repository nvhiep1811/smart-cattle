package com.smartcattle.core_service.integration.ai;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionScopeMetricsTest {
    @Test void recordsOnlyBoundedDecisionAndRequireModeLabels() {
        var registry = new SimpleMeterRegistry();
        try {
            var metrics = new VisionScopeMetrics(registry);
            metrics.record("ACCEPTED", true, Duration.ofMillis(12));
            assertThat(registry.get("smartcattle.vision.scope.requests")
                .tags("decision", "ACCEPTED", "require_mode", "required").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.vision.scope.duration")
                .tags("decision", "ACCEPTED", "require_mode", "required").timer().count()).isEqualTo(1);
            assertThatThrownBy(() -> metrics.record("farm-private-id", false, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(registry.getMeters()).hasSize(2);
        } finally { registry.close(); }
    }
}
