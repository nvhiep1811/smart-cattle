package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationRetentionProperties;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.notifications.retention", name = "scheduling-enabled", havingValue = "true", matchIfMissing = true)
class NotificationRetentionScheduler {
    private final NotificationRetentionService retention;
    private final NotificationRetentionProperties properties;
    private final MeterRegistry meters;

    @Scheduled(scheduler = "notificationRetentionTaskScheduler", fixedDelayString = "${app.notifications.retention.poll-delay:PT5M}",
            initialDelayString = "${app.notifications.retention.poll-delay:PT5M}")
    void purge() {
        if (!properties.schedulingEnabled()) return;
        try {
            var result = retention.purgeExpired();
            meters.counter("smartcattle.notification.retention", "kind", "event").increment(result.events());
            meters.counter("smartcattle.notification.retention", "kind", "receipt").increment(result.receipts());
            meters.counter("smartcattle.notification.retention", "kind", "installation").increment(result.installations());
        } catch (RuntimeException unavailable) {
            meters.counter("smartcattle.notification.retention", "kind", "error").increment();
        }
    }
    @Bean
    static ThreadPoolTaskScheduler notificationRetentionTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1); scheduler.setThreadNamePrefix("notification-retention-");
        scheduler.setRemoveOnCancelPolicy(true); scheduler.setAwaitTerminationSeconds(5);
        return scheduler;
    }
}
