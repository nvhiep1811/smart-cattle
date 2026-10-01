package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/subscription/entitlements")
public class EntitlementController {
    private final EntitlementReadService service;

    @GetMapping
    public ApiResponse<EntitlementView> get(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        if (selectedFarm != null && !farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("Subscription entitlements retrieved", service.get(farmId));
    }
}
