package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Installation;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Register;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Registered;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Revoke;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Rotate;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/notification-installations/{id}")
@RequiredArgsConstructor
public class NotificationInstallationController {
    private final NotificationInstallationService service;
    @PutMapping
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:push-register:")
    public ApiResponse<Registered> register(@PathVariable UUID id, @Valid @RequestBody Register request) {
        return ApiResponse.success("SUCCESS", "Notification installation registered", service.register(id, request));
    }
    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:push-read:")
    public ApiResponse<Installation> find(@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Notification installation retrieved", service.find(id));
    }
    @PostMapping("/secret-rotations")
    @RateLimit(limit = 10, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:push-rotate:")
    public ApiResponse<Registered> rotate(@PathVariable UUID id, @Valid @RequestBody Rotate request) {
        return ApiResponse.success("SUCCESS", "Notification installation secret rotated", service.rotate(id, request));
    }
    @DeleteMapping
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:push-revoke:")
    public ApiResponse<Installation> revoke(@PathVariable UUID id, @Valid @RequestBody Revoke request) {
        return ApiResponse.success("SUCCESS", "Notification installation revoked", service.revoke(id, request));
    }
}
