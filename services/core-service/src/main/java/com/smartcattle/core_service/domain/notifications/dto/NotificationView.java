package com.smartcattle.core_service.domain.notifications.dto;

import java.time.Instant;
import java.util.UUID;

public record NotificationView(UUID id, UUID farmId, String type, String title, String content,
        String priority, Instant sentAt, Instant readAt, String relatedResourceType, UUID relatedResourceId) {}
