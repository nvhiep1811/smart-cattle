package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("app.diagnosis")
public record DiagnosisProperties(
    @DefaultValue("15m") Duration previewTtl,
    @DefaultValue("30s") Duration saveLease,
    @DefaultValue("5242880") int maxImageBytes
) {
    public DiagnosisProperties {
        if (previewTtl == null || previewTtl.isZero() || previewTtl.isNegative()
            || previewTtl.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("Diagnosis preview TTL must be between one second and 24 hours");
        }
        if (saveLease == null || saveLease.isZero() || saveLease.isNegative()
            || saveLease.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("Diagnosis save lease must be between one second and five minutes");
        }
        if (maxImageBytes < 1 || maxImageBytes > 10 * 1024 * 1024) {
            throw new IllegalArgumentException("Diagnosis image limit must be between 1 byte and 10 MiB");
        }
    }
}
