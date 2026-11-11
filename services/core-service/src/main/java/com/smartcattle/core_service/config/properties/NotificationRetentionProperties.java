package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.notifications.retention")
public record NotificationRetentionProperties(@DefaultValue("true") boolean schedulingEnabled,
        @DefaultValue("100") int batchSize) {
    public NotificationRetentionProperties {
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid notification retention batch size");
    }
}
