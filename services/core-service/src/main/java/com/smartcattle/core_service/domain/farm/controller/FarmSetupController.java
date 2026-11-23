package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.farm.dto.FarmSetupDto;
import com.smartcattle.core_service.domain.farm.service.FarmSetupService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/setup")
@ConditionalOnProperty(prefix = "app.account-onboarding", name = "enabled", havingValue = "true")
public class FarmSetupController {
    private final FarmSetupService setup;

    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:farm-setup-read:")
    public ApiResponse<FarmSetupDto> get(@PathVariable UUID farmId) {
        return ApiResponse.success("SUCCESS", "Farm setup retrieved", setup.get(farmId));
    }

    @PatchMapping
    @RateLimit(limit = 30, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:farm-setup-write:")
    public ApiResponse<FarmSetupDto> update(@PathVariable UUID farmId,
            @RequestHeader(name = "Idempotency-Key", required = false) String key, @RequestBody FarmSetupDto.Update request) {
        return ApiResponse.success("SUCCESS", "Farm setup updated", setup.update(farmId, key, request));
    }
}
