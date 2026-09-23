package com.smartcattle.core_service.config.properties;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Bounds provider lookups for the same payment order across application instances. */
@ConfigurationProperties("app.payos.reconciliation")
public record PayOsReconciliationProperties(
        @DefaultValue("30s") Duration minInterval) {
    public PayOsReconciliationProperties {
        if (minInterval == null || minInterval.isNegative() || minInterval.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("payOS reconciliation interval must be between 0 and 1 hour");
        }
    }
}
