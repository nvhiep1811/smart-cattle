package com.smartcattle.core_service.domain.notifications.api;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Implemented by Operations persistence; caller owns the farm lock and reads business time after it. */
public interface ReminderNotificationSource {
    List<NotificationEvent> due(UUID farm, LocalDateTime now, LocalDateTime until, Instant auditAt);
}
