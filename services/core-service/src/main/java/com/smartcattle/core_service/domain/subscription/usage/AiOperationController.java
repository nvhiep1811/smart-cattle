package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/ai-requests")
public class AiOperationController {
    private final AiUsageReadService service;

    @GetMapping("/{operationId}")
    @RateLimit(limit = 60, keyPrefix = "ai_operation_read:")
    public ApiResponse<AiOperationView> get(@PathVariable UUID farmId, @PathVariable UUID operationId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        if (selectedFarm != null && !farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("AI request status retrieved", service.status(farmId, operationId));
    }
}
