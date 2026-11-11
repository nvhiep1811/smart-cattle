package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.support.repository.SupportTicketNotificationRepository;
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
public class SupportTicketNotificationPublisher {
    public enum Event { REPLY, STATUS_CHANGED, AUTO_CLOSED }
    private final SupportTicketNotificationRepository source;
    private final NotificationEvents events;

    /** Workflow/audit is committed with the occurrence; informational alerts remain allowed at READ_ONLY. */
    public void changed(UUID ticket, UUID actor, Event event) {
        Code code = switch (event) {
            case REPLY -> Code.SUPPORT_REPLY;
            case STATUS_CHANGED -> Code.SUPPORT_STATUS_CHANGED;
            case AUTO_CLOSED -> Code.SUPPORT_AUTO_CLOSED;
        };
        Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
        for (var recipient : source.recipients(ticket, actor, code)) {
            events.publish(new NotificationEvent(recipient.farmId(), recipient.userId(), recipient.membershipId(), code,
                    ticket, recipient.revision(), actor, Map.of(), expiry));
        }
    }
}
