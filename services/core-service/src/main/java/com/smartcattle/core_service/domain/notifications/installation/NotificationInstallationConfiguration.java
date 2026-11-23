package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.config.properties.PushNotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

@Configuration(proxyBeanMethods = false)
class NotificationInstallationConfiguration {
    @Bean
    @ConditionalOnExpression("${app.notifications.push.registration-enabled:false} or ${app.notifications.push.delivery.enabled:false}")
    InstallationTokenCipher installationTokenCipher(PushNotificationProperties properties) {
        if (properties.projectId() == null || properties.environment() == null
                || !properties.environment().matches("[a-z][a-z0-9-]{0,31}"))
            throw new IllegalArgumentException("Invalid push registration configuration");
        return new InstallationTokenCipher(properties.encryptionKey());
    }
}
