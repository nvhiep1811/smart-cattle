package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/subscription/orders")
public class SubscriptionOrderController {
    private final SubscriptionOrderService service;

    @PostMapping
    public ApiResponse<SubscriptionOrderDto> prepare(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody PrepareSubscriptionOrderRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription order prepared", service.prepare(farmId, key, request));
    }

    @GetMapping("/{orderId}")
    public ApiResponse<SubscriptionOrderDto> get(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription order retrieved", service.get(farmId, orderId));
    }

    private void checkSelector(UUID farm, UUID selected) {
        if (selected != null && !selected.equals(farm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
