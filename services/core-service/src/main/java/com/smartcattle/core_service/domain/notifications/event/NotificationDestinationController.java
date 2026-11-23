package com.smartcattle.core_service.domain.notifications.event;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/notifications/events")
public class NotificationDestinationController {
    private final NotificationDestinationService service;
    @GetMapping("/{id}/destination")
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:notification-destination:")
    public ApiResponse<NotificationDestination> resolve(@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Notification destination resolved", service.resolve(id));
    }
}
