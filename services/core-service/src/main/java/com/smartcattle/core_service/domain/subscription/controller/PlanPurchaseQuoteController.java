package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.pricing.PlanPurchaseQuoteService;
import com.smartcattle.core_service.domain.subscription.pricing.PlanPurchaseQuoteService.FieldError;
import com.smartcattle.core_service.domain.subscription.pricing.PlanPurchaseQuoteService.PurchaseQuote;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class PlanPurchaseQuoteController {
    private final PlanPurchaseQuoteService quotes;

    public record Request(@NotNull UUID planId, @Positive Integer cows, @Positive Integer billingPeriodMonths) {
        public Request(UUID planId, Integer cows) { this(planId, cows, null); }
    }

    @PostMapping({"/subscription/quote", "/account/quote"})
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "subscription_purchase_quote:", actorScoped = true)
    public ApiResponse<PurchaseQuote> quote(@RequestHeader("X-Farm-Id") UUID farmId,
            @Valid @RequestBody Request request) {
        return ApiResponse.success("Subscription quote calculated",
                quotes.quote(farmId, request.planId(), request.cows(), request.billingPeriodMonths()));
    }

    @ExceptionHandler(FieldError.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> invalidQuote(FieldError error) {
        return ResponseEntity.badRequest().body(ApiResponse.<Map<String, String>>builder()
                .code(ErrorCode.INVALID_INPUT.getCode()).message(ErrorCode.INVALID_INPUT.getDefaultMessage())
                .data(Map.of(error.field(), error.getMessage())).build());
    }
}
