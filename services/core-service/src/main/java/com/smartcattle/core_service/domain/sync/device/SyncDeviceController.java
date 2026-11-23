package com.smartcattle.core_service.domain.sync.device;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.Device;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.RegisterRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/sync/devices")
public class SyncDeviceController {
    private final SyncDeviceService service;

    @PostMapping
    @RateLimit(limit = 30, durationSeconds = 60, keyPrefix = "rate_limit:sync-device-register:")
    public ApiResponse<Device> register(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @Valid @RequestBody RegisterRequest request) {
        return ApiResponse.success("SUCCESS", "Sync device registered", service.register(farm, request));
    }

    @PostMapping("/{id}/revoke")
    @RateLimit(limit = 30, durationSeconds = 60, keyPrefix = "rate_limit:sync-device-revoke:")
    public ApiResponse<Device> revoke(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Sync device revoked", service.revoke(farm, id));
    }
}
