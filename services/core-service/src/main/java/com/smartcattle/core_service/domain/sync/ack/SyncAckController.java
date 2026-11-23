package com.smartcattle.core_service.domain.sync.ack;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/sync/ack")
public class SyncAckController {
    private final SyncAckService service;

    @PostMapping
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "rate_limit:sync-ack:")
    public ApiResponse<SyncAckDtos.Response> ack(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @Valid @RequestBody SyncAckDtos.Request request) {
        return ApiResponse.success("SUCCESS", "Synchronization acknowledged", service.ack(farm, request));
    }
}
