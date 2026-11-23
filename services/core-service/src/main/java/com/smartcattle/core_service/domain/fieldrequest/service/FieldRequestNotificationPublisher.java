package com.smartcattle.core_service.domain.fieldrequest.service;

import com.smartcattle.core_service.domain.fieldrequest.repository.FieldRequestNotificationRepository;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FieldRequestNotificationPublisher {
    private final FieldRequestNotificationRepository source;
    private final NotificationEvents events;
    public void created(UUID farm, UUID request) { publish(farm, request, Code.FIELD_REQUEST_CREATED); }
    public void decided(UUID farm, UUID request) { publish(farm, request, Code.FIELD_REQUEST_DECIDED); }
    private void publish(UUID farm, UUID request, Code code) {
        Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
        for (var recipient : source.recipients(farm, request, code)) {
            events.publish(new NotificationEvent(farm, recipient.userId(), recipient.membershipId(), code, request,
                    recipient.revision(), recipient.actor(), recipient.params(), expiry));
        }
    }
}
