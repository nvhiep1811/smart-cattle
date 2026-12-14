package com.smartcattle.core_service.domain.platform.notice;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** The Super Admin bell. Every route re-checks SUPER_ADMIN on the server. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/notifications")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformNoticeController {
    private final PlatformNotices notices;

    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:admin-notices:")
    public ApiResponse<PlatformNoticeView.Inbox> inbox() {
        return ApiResponse.success("Platform notifications retrieved", notices.inbox());
    }

    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:admin-notices-read:")
    @PostMapping("/{id}/read")
    public ApiResponse<Void> read(@PathVariable UUID id) {
        notices.markRead(id);
        return ApiResponse.success("Notification marked as read", null);
    }

    /** Opening a ticket or conversation in the console clears its rows. */
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:admin-notices-read:")
    @PostMapping("/subjects/{subjectId}/read")
    public ApiResponse<Map<String, Integer>> readSubject(@PathVariable UUID subjectId) {
        return ApiResponse.success("Notifications marked as read", Map.of("read", notices.markSubjectRead(subjectId)));
    }

    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:admin-notices-read:")
    @PostMapping("/read-all")
    public ApiResponse<Map<String, Integer>> readAll() {
        return ApiResponse.success("Notifications marked as read", Map.of("read", notices.markAllRead()));
    }
}
