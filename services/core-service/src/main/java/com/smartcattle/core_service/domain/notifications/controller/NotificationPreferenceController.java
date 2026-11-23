package com.smartcattle.core_service.domain.notifications.controller;

import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;
import com.smartcattle.core_service.domain.notifications.service.NotificationPreferenceService;

import com.smartcattle.core_service.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/notifications/preferences")
public class NotificationPreferenceController {
    private final NotificationPreferenceService service;

    @GetMapping
    public ApiResponse<NotificationPreferences> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm) {
        return ApiResponse.success("SUCCESS", "Notification preferences", service.get(farm));
    }

    @PutMapping
    public ApiResponse<NotificationPreferences> replace(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @Valid @RequestBody NotificationPreferences preferences) {
        return ApiResponse.success("SUCCESS", "Notification preferences saved", service.replace(farm, preferences));
    }
}
