package com.smartcattle.core_service.domain.notifications.api;

import java.util.UUID;

/** Transactional occurrence publication; selected channels are queued, never sent inline. */
public interface WorkNotifications {
    void assigned(UUID farm, UUID task);
    void completed(UUID farm, UUID task, UUID actor);
    void replanRequired(UUID farm, UUID task);
}
