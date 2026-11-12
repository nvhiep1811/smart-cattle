package com.smartcattle.core_service.config.properties;

import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.notifications.push")
public record PushNotificationProperties(@DefaultValue("false") boolean registrationEnabled,
        UUID projectId, @DefaultValue("development") String environment,
        @DefaultValue("") String encryptionKey) {
    @Override public String toString() { return "PushNotificationProperties[redacted]"; }
}
