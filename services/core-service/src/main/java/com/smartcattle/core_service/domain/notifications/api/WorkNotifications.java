package com.smartcattle.core_service.domain.notifications.api;

import java.util.UUID;

/** Transactional, deduplicated in-app publication; no external delivery. */
public interface WorkNotifications {
    void assigned(UUID farm, UUID task);
    void completed(UUID farm, UUID task, UUID actor);
    void replanRequired(UUID farm, UUID task);
}
