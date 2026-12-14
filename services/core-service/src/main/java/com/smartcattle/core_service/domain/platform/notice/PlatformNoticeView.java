package com.smartcattle.core_service.domain.platform.notice;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One bell row. {@code details} holds display values only (farm name, snippet, plan, amount), never ids or secrets. */
public record PlatformNoticeView(
        UUID id,
        PlatformNoticeKind kind,
        PlatformNoticeKind.Group group,
        UUID subjectId,
        UUID farmId,
        String farmName,
        Map<String, Object> details,
        int count,
        Instant createdAt,
        Instant readAt) {

    /** The bell: newest rows, unread totals per group for the sidebar badges. */
    public record Inbox(java.util.List<PlatformNoticeView> items, long unread, Map<PlatformNoticeKind.Group, Long> unreadByGroup) {}
}
