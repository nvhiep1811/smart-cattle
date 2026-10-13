package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.common.paging.PageResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class FeedingReportDtos {
    private FeedingReportDtos() { }

    public record Report(UUID farmId, LocalDate from, LocalDate to, long activeLogCount,
                         BigDecimal totalCost, List<FeedTypeTotal> byFeedType,
                         PageResponse<FeedLogRow> logs) { }

    public record FeedTypeTotal(UUID feedTypeId, String currentName, String unit, BigDecimal totalQuantity,
                                BigDecimal knownQuantityKg, long convertedLogCount, long unconvertedLogCount,
                                BigDecimal totalCost) { }

    public record FeedLogRow(UUID id, UUID feedTypeId, String unit, LocalDateTime fedAt,
                             BigDecimal quantity, BigDecimal quantityKg, BigDecimal unitPrice,
                             BigDecimal costAmount, UUID barnId, UUID productionBatchId, String note) { }
}
