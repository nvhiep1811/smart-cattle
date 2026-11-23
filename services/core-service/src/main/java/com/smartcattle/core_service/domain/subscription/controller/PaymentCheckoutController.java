package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentCheckoutDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.service.PaymentCheckoutService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/subscription/orders/{orderId}")
public class PaymentCheckoutController {
    private final PaymentCheckoutService service;

    @PostMapping("/checkout")
    public ApiResponse<PaymentCheckoutDto> checkout(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Payment checkout prepared", service.checkout(farmId, orderId));
    }

    @PostMapping("/reconcile")
    public ApiResponse<PaymentCheckoutDto> reconcile(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Payment reconciliation completed", service.reconcile(farmId, orderId));
    }

    @PostMapping("/cancel")
    @RateLimit(limit = 10, keyPrefix = "subscription_order_cancel:")
    public ApiResponse<SubscriptionOrderDto> cancel(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription order cancelled", service.cancel(farmId, orderId));
    }

    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (selectedFarm != null && !selectedFarm.equals(farmId)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }
}
