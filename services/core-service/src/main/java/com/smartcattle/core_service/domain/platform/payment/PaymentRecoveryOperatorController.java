package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Parked;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.EventException;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.RetryRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/payments/recovery")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PaymentRecoveryOperatorController {
    private final PaymentRecoveryOperatorService operators;

    @GetMapping("/events")
    @RateLimit(limit=30,durationSeconds=60,keyPrefix="payment_recovery_read:",actorScoped=true)
    public ApiResponse<List<EventException>> events(@RequestParam(defaultValue="25") int limit,
                                                   @RequestParam(defaultValue="0") int offset) {
        return ApiResponse.success("Payment events requiring reconciliation retrieved",operators.events(limit,offset));
    }

    @GetMapping
    @RateLimit(limit=30, durationSeconds=60, keyPrefix="payment_recovery_read:", actorScoped=true)
    public ApiResponse<List<Parked>> parked(@RequestParam Kind kind, @RequestParam(defaultValue = "25") int limit) {
        return ApiResponse.success("Payments requiring operator attention retrieved", operators.parked(kind, limit));
    }

    @PostMapping("/{kind}/{orderId}/retry")
    @RateLimit(limit=5, durationSeconds=60, keyPrefix="payment_recovery_retry:", actorScoped=true)
    public ApiResponse<Void> retry(@PathVariable Kind kind, @PathVariable UUID orderId,
                                   @Valid @RequestBody RetryRequest request) {
        operators.requeue(kind, orderId, request.expectedVersion(), request.reason());
        return ApiResponse.success("Payment recovery queued", null);
    }
}
