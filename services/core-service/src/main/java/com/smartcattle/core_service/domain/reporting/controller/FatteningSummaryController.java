package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.Summary;
import com.smartcattle.core_service.domain.reporting.service.FatteningSummaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class FatteningSummaryController {
    private final FatteningSummaryService service;

    @GetMapping("/production-batches/{batchId}/fattening")
    @RateLimit(limit = 30, keyPrefix = "fattening_summary:", actorScoped = true)
    public ApiResponse<Summary> get(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID batchId,
            @RequestParam LocalDateTime from,
            @RequestParam LocalDateTime to) {
        return ApiResponse.success("SUCCESS", "Fattening summary retrieved",
                service.summary(farm, batchId, from, to));
    }
}
