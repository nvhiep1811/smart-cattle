package com.smartcattle.core_service.common.observability;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/operations/health")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class OperationsHealthController {
    private final OperationsHealthService service;

    @GetMapping
    @RateLimit(limit = 30, durationSeconds = 60)
    public ResponseEntity<ApiResponse<OperationsHealthDto>> get() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success("Operational queue telemetry retrieved", service.snapshot()));
    }
}
