package com.smartcattle.core_service.domain.subscription.usage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.ai.usage")
public record AiUsageProperties(@DefaultValue("PT15M") Duration deadline,
        @DefaultValue("PT1M") Duration pollDelay, @DefaultValue("100") int batchSize,
        @DefaultValue("10") int visionRequestsPerMinute) {
    public AiUsageProperties {
        if (deadline == null || deadline.compareTo(Duration.ofMinutes(1)) < 0
                || deadline.compareTo(Duration.ofHours(1)) > 0
                || pollDelay == null || pollDelay.compareTo(Duration.ofSeconds(10)) < 0
                || pollDelay.compareTo(Duration.ofMinutes(5)) > 0
                || batchSize < 1 || batchSize > 1000 || visionRequestsPerMinute < 1 || visionRequestsPerMinute > 1000) {
            throw new IllegalArgumentException("AI usage recovery limits are outside supported bounds");
        }
    }

    public void validateExternalBound(Duration externalBound) {
        if (externalBound == null || externalBound.isNegative() || deadline.compareTo(externalBound) <= 0) {
            throw new IllegalArgumentException("AI admission deadline must exceed the bounded external-call chain");
        }
    }
}
