package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Choose;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.ChoiceReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.View;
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
@RequestMapping("/farms/{farmId}/subscription/orders/{orderId}/payment-resolution")
public class PaidUpgradeResolutionController {
    private final PaidUpgradeResolutionService resolutions;

    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "upgrade_resolution_read:", actorScoped = true)
    public ApiResponse<View> get(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Payment resolution status retrieved", resolutions.status(farmId, orderId));
    }

    @PostMapping
    @RateLimit(limit = 10, durationSeconds = 60, keyPrefix = "upgrade_resolution_choose:", actorScoped = true)
    public ApiResponse<ChoiceReceipt> choose(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Choose request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("Payment resolution choice recorded", resolutions.request(farmId, orderId, key, request));
    }

    private void checkSelector(UUID farm, UUID selectedFarm) {
        if (selectedFarm != null && !selectedFarm.equals(farm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
