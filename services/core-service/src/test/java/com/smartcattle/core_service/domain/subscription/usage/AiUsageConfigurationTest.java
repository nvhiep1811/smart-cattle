package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.integration.ai.VisionProperties;
import java.net.URI;
import java.time.Duration;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsageConfigurationTest {
    @Test void twoCallChainFitsAdmissionDeadline() {
        var settings = new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10);
        assertThat(settings.deadline()).isGreaterThan(Duration.ofSeconds(20));
        settings.validateExternalBound(Duration.ofSeconds(20));
        assertThatThrownBy(() -> settings.validateExternalBound(settings.deadline())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsDeadlineBelowActualVisionPlusStorageBoundEvenWhenProviderDisabled() {
        var settings = new AiUsageProperties(Duration.ofMinutes(3), Duration.ofMinutes(1), 100, 10);
        var vision = new VisionProperties(false, URI.create("http://vision-service:8000"), "",
                Duration.ofSeconds(1), Duration.ofSeconds(61), 2, 65536);
        assertThatThrownBy(() -> new AiUsageConfiguration().aiUsageClock(settings, vision))
                .isInstanceOf(IllegalArgumentException.class);
        var defaultSettings = new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10);
        assertThat(new AiUsageConfiguration().aiUsageClock(defaultSettings, vision).getZone()).isEqualTo(ZoneOffset.UTC);
    }
}
