package com.smartcattle.core_service.domain.notifications.controller;

import com.smartcattle.core_service.domain.notifications.service.NotificationInboxService;
import com.smartcattle.core_service.domain.notifications.dto.NotificationView;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/notifications")
public class NotificationInboxController {
    private final NotificationInboxService service;
    @GetMapping
    public ApiResponse<PageResponse<NotificationView>> list(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Notifications", service.list(farm, unreadOnly, page, size));
    }
    @PatchMapping("/{id}/read")
    public ApiResponse<NotificationView> read(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Notification read", service.read(farm, id));
    }
}
