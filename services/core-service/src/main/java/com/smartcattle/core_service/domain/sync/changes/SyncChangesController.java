package com.smartcattle.core_service.domain.sync.changes;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.sync.changes.SyncChangesDtos.Page;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/sync/changes")
public class SyncChangesController {
    private final SyncChangesService service;

    @GetMapping
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "rate_limit:sync-changes:")
    public ApiResponse<Page> page(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestParam UUID deviceId, @RequestParam String cursor, @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.success("SUCCESS", "Offline changes", service.page(farm, deviceId, cursor, limit));
    }
}
