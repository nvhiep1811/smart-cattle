package com.smartcattle.core_service.domain.notifications.dto;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record NotificationView(UUID id, UUID farmId, String type, String title, String content,
        String priority, Instant sentAt, Instant readAt, String relatedResourceType, UUID relatedResourceId,
        String eventCode, Map<String, Object> eventParams) {
    public NotificationView {
        eventParams = eventParams == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(eventParams));
    }
    public NotificationView(UUID id, UUID farmId, String type, String title, String content,
            String priority, Instant sentAt, Instant readAt, String relatedResourceType, UUID relatedResourceId) {
        this(id, farmId, type, title, content, priority, sentAt, readAt, relatedResourceType, relatedResourceId, null, Map.of());
    }
}
