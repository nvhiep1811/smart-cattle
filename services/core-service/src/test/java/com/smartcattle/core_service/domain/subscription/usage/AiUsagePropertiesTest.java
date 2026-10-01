package com.smartcattle.core_service.domain.subscription.usage;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsagePropertiesTest {
    @Test void bindsRecoveryDefaultsWithoutACommercialQuotaDefault() {
        var properties = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("app.ai.usage", Bindable.of(AiUsageProperties.class));
        properties.validateExternalBound(Duration.ofMinutes(3));
        assertThat(properties.deadline()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.pollDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(properties.batchSize()).isEqualTo(100);
        assertThat(properties.visionRequestsPerMinute()).isEqualTo(10);
    }

    @Test void rejectsBoundsThatMakeAdmissionOrRecoveryUnsafe() {
        for (Duration deadline : new Duration[]{Duration.ZERO, Duration.ofSeconds(59), Duration.ofMinutes(61)}) {
            assertThatThrownBy(() -> new AiUsageProperties(deadline, Duration.ofMinutes(1), 100, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (Duration poll : new Duration[]{Duration.ofSeconds(9), Duration.ofMinutes(6)}) {
            assertThatThrownBy(() -> new AiUsageProperties(Duration.ofMinutes(15), poll, 100, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (int count : new int[]{0, 1001}) {
            assertThatThrownBy(() -> new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), count, 10))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, count))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void deadlineMustBeStrictlyLongerThanTheBoundedExternalChain() {
        var properties = new AiUsageProperties(Duration.ofMinutes(3), Duration.ofMinutes(1), 100, 10);
        assertThatThrownBy(() -> properties.validateExternalBound(Duration.ofMinutes(3)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.validateExternalBound(Duration.ofMinutes(4)))
                .isInstanceOf(IllegalArgumentException.class);
        properties.validateExternalBound(Duration.ofMinutes(2));
    }
}
