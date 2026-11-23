package com.smartcattle.core_service.config.properties;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.notifications.push.delivery")
public record PushDeliveryProperties(@DefaultValue("false") boolean enabled,
        @DefaultValue("true") boolean schedulingEnabled, @DefaultValue("20") int batchSize,
        @DefaultValue("5") int maxAttempts, @DefaultValue("PT1M") Duration leaseDuration,
        @DefaultValue("PT30S") Duration retryBaseDelay, @DefaultValue("PT15M") Duration receiptDelay,
        @DefaultValue("PT10S") Duration httpTimeout, @DefaultValue("") String accessToken) {
    public PushDeliveryProperties {
        if (batchSize < 1 || batchSize > 100 || maxAttempts < 1 || maxAttempts > 10
                || !between(leaseDuration, Duration.ofSeconds(30), Duration.ofMinutes(5))
                || !between(retryBaseDelay, Duration.ofSeconds(1), Duration.ofHours(1))
                || !between(receiptDelay, Duration.ofMinutes(1), Duration.ofHours(1))
                || !between(httpTimeout, Duration.ofSeconds(1), Duration.ofSeconds(30))
                || httpTimeout.compareTo(leaseDuration) >= 0
                || (enabled && (accessToken == null || accessToken.isEmpty() || accessToken.length() > 4096
                    || !accessToken.chars().allMatch(c -> c >= 33 && c <= 126))))
            throw new IllegalArgumentException("Invalid push delivery configuration");
    }
    private static boolean between(Duration value, Duration min, Duration max) {
        return value != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }
    @Override public String toString() { return "PushDeliveryProperties[redacted]"; }
}
