package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerAccountOverviewService;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerAccountOverviewService.Capabilities;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerAccountOverviewService.Overview;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class OwnerAccountOverviewController {
    private final OwnerAccountOverviewService overview;

    @GetMapping("/account/overview")
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "owner_account_overview:", actorScoped = true)
    public ApiResponse<Overview> get(@RequestHeader("X-Farm-Id") UUID farmId) {
        return ApiResponse.success("Owner account overview retrieved", overview.get(farmId));
    }

    @GetMapping("/account/capabilities")
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "owner_account_capabilities:", actorScoped = true)
    public ApiResponse<Capabilities> capabilities(@RequestHeader("X-Farm-Id") UUID farmId) {
        return ApiResponse.success("Owner account capabilities retrieved", overview.capabilities(farmId));
    }
}
