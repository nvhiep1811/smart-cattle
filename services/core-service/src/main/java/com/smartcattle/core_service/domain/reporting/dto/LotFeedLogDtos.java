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
            boolean inFcrWindow,
            /** The meal it was for: the plan item's slot on its day, else the task's start (task logs only). */
            LocalDateTime mealAt,
            /** Minutes fed after (+) or before (−) mealAt; null without a meal. */
            Integer lateMinutes,
            /** When the server received the hand-in (differs from fedAt when it was kept with no signal). */
            LocalDateTime receivedAt) { }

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
            List<FeedTypeTotal> totals,
            Punctuality punctuality) { }

    /**
     * The FCR period's task feedings against their meals: on time within {@code onTimeMinutes} either way, late or
     * early beyond it; {@code sentLater}: received more than {@code sentLaterMinutes} after being done (no signal).
     */
    public record Punctuality(
            int onTimeMinutes,
            int sentLaterMinutes,
            int meals,
            int onTime,
            int late,
            int early,
            int sentLater) { }

    public record WeighRound(
            LocalDate date,
            int weighedCount,
            int presentCount,
            boolean intakeDay) { }
}
