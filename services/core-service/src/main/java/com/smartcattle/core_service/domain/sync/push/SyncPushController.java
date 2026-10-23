package com.smartcattle.core_service.domain.sync.push;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Response;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class SyncPushController {
    private static final int MAX_BYTES = 256 * 1024;
    private final SyncPushService service;

    @PostMapping(value = "/sync/push", consumes = "application/json")
    @RateLimit(limit = 30, durationSeconds = 60, keyPrefix = "rate_limit:sync-push:")
    public ResponseEntity<ApiResponse<Response>> push(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm, HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            return ResponseEntity.status(413).body(ApiResponse.error("INVALID_INPUT", "Sync body exceeds 256 KiB"));
        }
        return ResponseEntity.ok(ApiResponse.success("SUCCESS", "Sync results", service.push(farm, bytes)));
    }
}
