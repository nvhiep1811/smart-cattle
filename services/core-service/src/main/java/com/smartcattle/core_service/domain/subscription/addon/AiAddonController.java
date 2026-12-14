package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonLotsOverviewDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonOrderDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonSkuDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.PrepareAiAddonOrderRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AiAddonController {
    private final AiAddonService service;

    @GetMapping("/ai-addon-skus")
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "ai_addon_skus:", actorScoped = true)
    public ApiResponse<List<AiAddonSkuDto>> catalog() {
        return ApiResponse.success("AI add-on catalog retrieved", service.listPublicCatalog());
    }

    @PostMapping("/farms/{farmId}/ai-addon-orders")
    @RateLimit(limit = 20, durationSeconds = 60, keyPrefix = "ai_addon_order_prepare:", actorScoped = true)
    public ApiResponse<AiAddonOrderDto> prepareOrder(
            @PathVariable UUID farmId,
            @Valid @RequestBody PrepareAiAddonOrderRequest request) {
        return ApiResponse.success("AI add-on order prepared", service.prepareOrder(farmId, request));
    }

    @GetMapping("/account/ai-addons/lots")
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "ai_addon_lots:", actorScoped = true)
    public ApiResponse<AiAddonLotsOverviewDto> lots(@RequestHeader("X-Farm-Id") UUID farmId) {
        return ApiResponse.success("AI add-on lots retrieved", service.getOwnerLots(farmId));
    }
}
