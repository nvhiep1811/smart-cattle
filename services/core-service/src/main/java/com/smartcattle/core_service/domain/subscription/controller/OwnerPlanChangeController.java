package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.pricing.OwnerPlanChangeService;
import com.smartcattle.core_service.domain.subscription.pricing.PlanPurchaseQuoteService.FieldError;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.ScheduledChange;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/account/scheduled-change")
@RequiredArgsConstructor
public class OwnerPlanChangeController {
    private final OwnerPlanChangeService changes;

    public record Request(@NotNull UUID planId, @Positive @Max(1000) Integer cows, @Positive Integer billingPeriodMonths) {
        public Request(UUID planId, Integer cows) { this(planId, cows, null); }
    }

    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "owner_scheduled_change:get", actorScoped = true)
    public ApiResponse<ScheduledChange> get(@RequestHeader("X-Farm-Id") UUID farm) {
        return ApiResponse.success("Scheduled plan change retrieved", changes.get(farm).orElse(null));
    }

    @PutMapping
    @RateLimit(limit = 20, durationSeconds = 60, keyPrefix = "owner_scheduled_change:put", actorScoped = true)
    public ApiResponse<ScheduledChange> schedule(@RequestHeader("X-Farm-Id") UUID farm, @Valid @RequestBody Request request) {
        return ApiResponse.success("Plan change scheduled",
                changes.schedule(farm, request.planId(), request.cows(), request.billingPeriodMonths()));
    }

    @DeleteMapping
    @RateLimit(limit = 20, durationSeconds = 60, keyPrefix = "owner_scheduled_change:delete", actorScoped = true)
    public ApiResponse<Void> cancel(@RequestHeader("X-Farm-Id") UUID farm) {
        changes.cancel(farm);
        return ApiResponse.success("Scheduled plan change cancelled", null);
    }

    @ExceptionHandler(FieldError.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> invalidChange(FieldError error) {
        return ResponseEntity.badRequest().body(ApiResponse.<Map<String, String>>builder()
                .code(ErrorCode.INVALID_INPUT.getCode()).message(ErrorCode.INVALID_INPUT.getDefaultMessage())
                .data(Map.of(error.field(), error.getMessage())).build());
    }
}
