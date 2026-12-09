package com.smartcattle.core_service.domain.notifications.event;

import java.util.UUID;

/** Navigation hints only. The destination's own API must independently authorize the resource. */
public record NotificationDestination(
        UUID eventId, UUID farmId, Kind destination, UUID resourceId, UUID inboxNotificationId) {
    public enum Kind {
        WORK_TASK, HEALTH_RECORD, SUPPORT_TICKET, FIELD_REQUEST, DELEGATED_PROPOSAL,
        VACCINATION_SESSION, CARE_SCHEDULE, FEEDING_SCHEDULE, VACCINATION_SCHEDULE, STOCK_ITEM, OWNER_PLAN_TERM
    }
}
