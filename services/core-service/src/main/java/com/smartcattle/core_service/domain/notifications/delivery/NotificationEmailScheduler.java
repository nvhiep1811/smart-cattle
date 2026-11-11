package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationEmailProperties;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Schedules binding/reconciliation only; the existing email worker retains all provider IO. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.notifications.email", name = "enabled", havingValue = "true")
public class NotificationEmailScheduler {
    private final NotificationEmailDispatcher delivery;
    private final NotificationEmailProperties properties;
    private final MeterRegistry meters;
    @Scheduled(scheduler = "notificationEmailTaskScheduler", fixedDelayString = "${app.notifications.email.poll-delay:PT30S}",
            initialDelayString = "${app.notifications.email.poll-delay:PT30S}")
    public void poll() {
        if (!properties.enabled() || !properties.schedulingEnabled()) return;
        try {
            delivery.enqueueBatch();
            meters.counter("smartcattle.notification.email", "phase", "worker", "outcome", "COMPLETED").increment();
        } catch (RuntimeException unavailable) {
            meters.counter("smartcattle.notification.email", "phase", "worker", "outcome", "ERROR").increment();
        }
    }
}
