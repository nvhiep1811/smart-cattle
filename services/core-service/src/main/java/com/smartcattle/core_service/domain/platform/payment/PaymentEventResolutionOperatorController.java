package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Command;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Receipt;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Case;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionService;
import jakarta.validation.Valid;
import java.util.UUID;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/payments/event-resolutions")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PaymentEventResolutionOperatorController {
    private final PaymentEventResolutionService resolutions;

    @GetMapping
    @RateLimit(limit=30,durationSeconds=60,keyPrefix="payment_event_resolution_queue:",actorScoped=true)
    public ApiResponse<List<Case>> queue(@RequestParam(defaultValue="25") int limit,@RequestParam(defaultValue="0") int offset) {
        return ApiResponse.success("Payment events requiring a decision retrieved",resolutions.queue(limit,offset));
    }

    @PostMapping("/{farmId}/{orderId}/{eventId}")
    @RateLimit(limit=10,durationSeconds=60,keyPrefix="payment_event_resolution:",actorScoped=true)
    public ApiResponse<Receipt> decide(@PathVariable UUID farmId,@PathVariable UUID orderId,@PathVariable UUID eventId,
            @RequestHeader("Idempotency-Key") String key,@Valid @RequestBody Command request) {
        return ApiResponse.success("Payment event resolution recorded",resolutions.decide(farmId,orderId,eventId,key,request));
    }
}
