package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/sync/bootstrap")
public class SyncBootstrapController {
    private final SyncBootstrapService service;

    @PostMapping
    @RateLimit(limit = 5, durationSeconds = 60, keyPrefix = "rate_limit:sync-bootstrap:")
    public ApiResponse<SyncBootstrapDtos.Started> start(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @Valid @RequestBody SyncBootstrapDtos.Request request) {
        return ApiResponse.success("SUCCESS", "Offline snapshot created", service.start(farm, request.deviceId()));
    }

    @GetMapping
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "rate_limit:sync-bootstrap-page:")
    public ApiResponse<SyncBootstrapDtos.Page> page(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam UUID deviceId, @RequestParam String cursor, @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.success("SUCCESS", "Offline snapshot page", service.page(farm, deviceId, cursor, limit));
    }
}
