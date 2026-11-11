package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.integration.email.EmailProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Does not create a sender; SMTP/Resend and their lifecycle remain with the existing email integration. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.notifications.email", name = "enabled", havingValue = "true")
class NotificationEmailConfiguration {
    @Bean
    ThreadPoolTaskScheduler notificationEmailTaskScheduler(EmailProperties email) {
        email.requirePublicWebOrigin();
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1); scheduler.setThreadNamePrefix("notification-email-");
        scheduler.setRemoveOnCancelPolicy(true); scheduler.setAwaitTerminationSeconds(5);
        return scheduler;
    }
}
