package com.smartcattle.core_service.domain.notifications.event;

import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class NotificationDestinationRepository {
    private final NotificationEventRepository events;

    Optional<NotificationEvent> current(UUID id, AuthenticationOrigin origin, Instant now) {
        return events.current(id, origin.userId(), now).filter(row -> row.tokenVersion() == origin.tokenVersion()
                && (row.authenticationCutoff() == null || origin.generation() > row.authenticationCutoff())).map(NotificationEventRepository.CurrentEvent::event);
    }

    Optional<UUID> inboxNotificationId(UUID id, AuthenticationOrigin origin, UUID farmId) {
        return events.inboxNotificationId(id, origin.userId(), farmId);
    }
}
