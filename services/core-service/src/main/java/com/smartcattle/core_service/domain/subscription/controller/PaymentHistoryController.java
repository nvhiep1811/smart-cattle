package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Status;
import com.smartcattle.core_service.domain.subscription.service.PaymentHistoryService;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/farms/{farmId}/subscription/payments")
public class PaymentHistoryController {
    private final PaymentHistoryService service;

    @GetMapping
    @RateLimit(limit = 60, durationSeconds = 60, keyPrefix = "payment_history:", actorScoped = true)
    public ApiResponse<PageResponse<PaymentHistoryDto>> list(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Status status, @RequestParam(required = false) Kind kind) {
        if (selectedFarm != null && !selectedFarm.equals(farmId)) throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("Payment transaction history retrieved", service.list(farmId, page, size, from, to, status, kind));
    }
}
