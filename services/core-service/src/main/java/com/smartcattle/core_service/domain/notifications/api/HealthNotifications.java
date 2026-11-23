package com.smartcattle.core_service.domain.notifications.api;

import java.util.UUID;

/** Priority comes from the recorded observation, never a new medical inference. */
public interface HealthNotifications {
    void recorded(UUID farm, UUID record);
}
