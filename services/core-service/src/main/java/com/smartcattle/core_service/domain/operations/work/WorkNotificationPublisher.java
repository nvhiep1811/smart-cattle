package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkNotificationPublisher implements WorkNotifications {
    private final WorkNotificationSourceRepository source;
    private final NotificationEvents events;
    @Override public void assigned(UUID farm, UUID task) { publish(farm, task, Code.WORK_ASSIGNED, null); }
    @Override public void completed(UUID farm, UUID task, UUID actor) { publish(farm, task, Code.WORK_COMPLETED, actor); }
    @Override public void replanRequired(UUID farm, UUID task) { publish(farm, task, Code.WORK_REPLAN_REQUIRED, null); }

    private void publish(UUID farm, UUID task, Code code, UUID actor) {
        Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
        for (var recipient : source.recipients(farm, task, code, actor)) {
            events.publish(new NotificationEvent(farm, recipient.userId(), recipient.membershipId(), code, task,
                    recipient.revision(), actor, Map.of(), expiry));
        }
    }
}
