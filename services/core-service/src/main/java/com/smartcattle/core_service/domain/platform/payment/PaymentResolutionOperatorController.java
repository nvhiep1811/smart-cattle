package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Confirm;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.OutcomeReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.RecordRefund;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.View;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/payments/resolutions")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PaymentResolutionOperatorController {
    private final PaidUpgradeResolutionService resolutions;

    @GetMapping
    @RateLimit(limit = 30, durationSeconds = 60, keyPrefix = "upgrade_resolution_queue:", actorScoped = true)
    public ApiResponse<List<View>> queue(@RequestParam(defaultValue = "25") int limit,
                                        @RequestParam(defaultValue = "0") int offset) {
        return ApiResponse.success("Payments awaiting an operator decision retrieved", resolutions.operatorQueue(limit, offset));
    }

    @PostMapping("/{farmId}/{orderId}/confirm")
    @RateLimit(limit = 5, durationSeconds = 60, keyPrefix = "upgrade_resolution_operator:", actorScoped = true)
    public ApiResponse<OutcomeReceipt> confirm(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Confirm request) {
        return ApiResponse.success("Payment resolution decision recorded", resolutions.confirm(farmId, orderId, key, request));
    }

    @PostMapping("/{farmId}/{orderId}/refund-record")
    @RateLimit(limit = 5, durationSeconds = 60, keyPrefix = "upgrade_resolution_operator:", actorScoped = true)
    public ApiResponse<OutcomeReceipt> recordRefund(@PathVariable UUID farmId, @PathVariable UUID orderId,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody RecordRefund request) {
        return ApiResponse.success("External refund recorded", resolutions.recordRefund(farmId, orderId, key, request));
    }
}
