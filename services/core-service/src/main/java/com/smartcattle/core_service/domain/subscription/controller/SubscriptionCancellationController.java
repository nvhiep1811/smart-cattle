package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationRequest;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionLifecycleDto;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionCancellationService;
import java.util.Map;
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
@RequestMapping("/farms/{farmId}/subscription")
public class SubscriptionCancellationController {
    private final SubscriptionCancellationService service;

    @PostMapping("/cancellation")
    public ApiResponse<SubscriptionCancellationDto> cancel(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody Map<String, Object> body) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUBSCRIPTION_CANCELLATION_SCHEDULED", "Cancellation scheduled for end of term",
                service.schedule(farmId, key, SubscriptionCancellationRequest.from(body)));
    }

    @GetMapping("/lifecycle")
    public ApiResponse<SubscriptionLifecycleDto> lifecycle(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Subscription lifecycle retrieved", service.lifecycle(farmId));
    }

    private void checkSelector(UUID farm, UUID selected) {
        if (selected != null && !selected.equals(farm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
