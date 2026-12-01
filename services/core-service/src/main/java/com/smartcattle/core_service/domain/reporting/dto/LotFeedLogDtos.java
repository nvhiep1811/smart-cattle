package com.smartcattle.core_service.domain.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class LotFeedLogDtos {
    private LotFeedLogDtos() { }

    public enum Meal { MORNING, AFTERNOON, OTHER }

    public enum Source { TASK, MANUAL }

    public record FeedLogItem(
            UUID id,
            LocalDateTime fedAt,
            LocalDateTime scheduledAt,
            Meal meal,
            UUID feedTypeId,
            String feedTypeName,
            BigDecimal quantity,
            String unit,
            BigDecimal quantityKg,
            BigDecimal unitPrice,
            BigDecimal costAmount,
            UUID workTaskId,
            String fedByName,
            String approvedByName,
            boolean autoApproved,
            String trough,
            int photoCount,
            Source source,
            String status,
            String voidReason,
            UUID predecessorId,
            String replacementReason,
            boolean inFcrWindow) { }

    public record FeedTypeTotal(
            UUID feedTypeId,
            String feedTypeName,
            String unit,
            long logCount,
            BigDecimal totalQuantity,
            BigDecimal totalQuantityKg,
            BigDecimal totalCost,
            BigDecimal medianUnitPrice) { }

    public record LotFeedLogsResponse(
            UUID batchId,
            LocalDateTime from,
            LocalDateTime to,
            LocalDateTime fcrFrom,
            LocalDateTime fcrTo,
            List<FeedLogItem> items,
            List<FeedTypeTotal> totals) { }

    public record WeighRound(
            LocalDate date,
            int weighedCount,
            int presentCount,
            boolean intakeDay) { }
}
