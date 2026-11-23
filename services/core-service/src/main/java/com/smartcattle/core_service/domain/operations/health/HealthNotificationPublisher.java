package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.domain.notifications.api.HealthNotifications;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Preserve the recorded severity; publication is not a medical urgency decision. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class HealthNotificationPublisher implements HealthNotifications {
    private final HealthNotificationSourceRepository source;
    private final NotificationEvents events;

    @Override public void recorded(UUID farm, UUID record) {
        Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
        for (var recipient : source.recipients(farm, record)) {
            events.publish(new NotificationEvent(farm, recipient.userId(), recipient.membershipId(), Code.HEALTH_RECORDED,
                    record, recipient.revision(), null, Map.of("severity", recipient.severity()), expiry));
        }
    }
}
