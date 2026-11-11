package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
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
@RequestMapping("/farms/{farmId}/subscription/upgrade-quotes")
public class UpgradeQuoteController {
    private final UpgradeQuoteService service;
    private final UpgradeExecutionService execution;
    private final UpgradeCheckoutService checkout;

    @PostMapping("/{quoteId}/checkout")
    @RateLimit(limit = 20,keyPrefix = "subscription_upgrade_checkout:")
    public ApiResponse<SubscriptionOrderDto> prepareCheckout(@PathVariable UUID farmId,@PathVariable UUID quoteId,
            @RequestHeader(value = "X-Farm-Id",required = false) UUID selectedFarm) {
        checkSelector(farmId,selectedFarm);
        return ApiResponse.success("Subscription upgrade checkout prepared",checkout.prepare(farmId,quoteId));
    }

    @GetMapping("/{quoteId}/application")
    @RateLimit(limit = 60,keyPrefix = "subscription_upgrade_application_read:")
    public ApiResponse<UpgradeApplicationDto> application(@PathVariable UUID farmId,@PathVariable UUID quoteId,
            @RequestHeader(value = "X-Farm-Id",required = false) UUID selectedFarm) {
        checkSelector(farmId,selectedFarm);
        return ApiResponse.success("Subscription upgrade receipt retrieved",execution.application(farmId,quoteId));
    }

    @PostMapping("/{quoteId}/accept")
    @RateLimit(limit = 20,keyPrefix = "subscription_upgrade_accept:")
    public ApiResponse<UpgradeApplicationDto> accept(@PathVariable UUID farmId,@PathVariable UUID quoteId,
            @RequestHeader(value = "X-Farm-Id",required = false) UUID selectedFarm) {
        checkSelector(farmId,selectedFarm);
        return ApiResponse.success("Subscription upgrade accepted",execution.acceptCredits(farmId,quoteId));
    }

    @PostMapping
    @RateLimit(limit = 20, keyPrefix = "subscription_upgrade_quote:")
    public ApiResponse<UpgradeQuoteDto> prepare(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody UpgradeQuoteRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription upgrade quote prepared", service.prepare(farmId, key, request));
    }

    @GetMapping("/{quoteId}")
    @RateLimit(limit = 60, keyPrefix = "subscription_upgrade_quote_read:")
    public ApiResponse<UpgradeQuoteDto> get(@PathVariable UUID farmId, @PathVariable UUID quoteId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription upgrade quote retrieved", service.get(farmId, quoteId));
    }

    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (selectedFarm != null && !selectedFarm.equals(farmId)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
