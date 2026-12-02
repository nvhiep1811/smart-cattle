package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.LotFeedLogsResponse;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.WeighRound;
import com.smartcattle.core_service.domain.reporting.service.LotFeedLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class LotFeedLogController {
    private final LotFeedLogService service;

    @GetMapping("/production-batches/{batchId}/feed-logs")
    @RateLimit(limit = 60, keyPrefix = "lot_feed_logs:", actorScoped = true)
    public ApiResponse<LotFeedLogsResponse> feedLogs(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID batchId,
            @RequestParam(required = false) LocalDateTime from,
            @RequestParam(required = false) LocalDateTime to,
            @RequestParam(required = false) LocalDateTime fcrFrom,
            @RequestParam(required = false) LocalDateTime fcrTo,
            @RequestParam(defaultValue = "false") boolean includeVoided) {
        return ApiResponse.success("SUCCESS", "Lot feed logs retrieved",
                service.feedLogs(farm, batchId, from, to, fcrFrom, fcrTo, includeVoided));
    }

    @GetMapping("/production-batches/{batchId}/weigh-rounds")
    @RateLimit(limit = 60, keyPrefix = "lot_weigh_rounds:", actorScoped = true)
    public ApiResponse<List<WeighRound>> weighRounds(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID batchId) {
        return ApiResponse.success("SUCCESS", "Lot weigh rounds retrieved",
                service.weighRounds(farm, batchId));
    }
}
