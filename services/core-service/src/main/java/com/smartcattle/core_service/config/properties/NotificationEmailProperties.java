package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.notifications.email")
public record NotificationEmailProperties(boolean enabled, Boolean schedulingEnabled, Integer batchSize) {
    public NotificationEmailProperties {
        schedulingEnabled = schedulingEnabled == null || schedulingEnabled;
        batchSize = batchSize == null ? 20 : batchSize;
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid notification email batch size");
    }
}
