package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VaccinationVerificationNotificationPublisher {
    private final VaccinationNotificationSourceRepository source;
    private final NotificationEvents events;
    @Transactional(propagation=Propagation.MANDATORY)
    public void publish(UUID farm,UUID session,long version,String eventType) {
        for (var recipient : source.recipients(farm, session, version, eventType))
            events.publish(new NotificationEvent(farm, recipient.userId(), recipient.membershipId(), Code.VACCINATION_REVIEW,
                    session, version + ":" + eventType, recipient.actorId(), Map.of("eventType", eventType), Instant.now().plus(24, ChronoUnit.HOURS)));
    }
}
