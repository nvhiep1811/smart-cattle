package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.PushDeliveryProperties;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Isolated from the existing default scheduler; no provider payload or identifiers are logged. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.notifications.push.delivery", name = "enabled", havingValue = "true")
class NotificationPushScheduler {
    private final NotificationPushDeliveryService delivery;
    private final PushDeliveryProperties properties;
    private final MeterRegistry meters;
    @Scheduled(scheduler = "notificationPushTaskScheduler", fixedDelayString = "${app.notifications.push.delivery.poll-delay:PT30S}",
            initialDelayString = "${app.notifications.push.delivery.poll-delay:PT30S}")
    void dispatch() {
        if (!properties.enabled() || !properties.schedulingEnabled()) return;
        try { delivery.pollReceipts(); delivery.dispatchBatch(); }
        catch (RuntimeException unavailable) {
            meters.counter("smartcattle.notification.push", "phase", "worker", "outcome", "ERROR").increment();
        }
    }
}
