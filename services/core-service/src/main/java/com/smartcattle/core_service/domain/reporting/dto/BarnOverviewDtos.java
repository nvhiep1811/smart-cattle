package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** GET /barns/overview: the "Chuồng trại" screen in one read. Health counts cover [healthFrom, today]. */
public final class BarnOverviewDtos {
    private BarnOverviewDtos() { }

    public record Overview(LocalDate today, LocalDate healthFrom, FarmSummary farm, List<BarnSummary> barns) { }

    /**
     * capacity, occupancy and barnCount cover active barns. attention* count active cattle (with or without a
     * barn) whose worst health record in the window is SEVERE or MODERATE. dailyGainKg is the mean, over animals
     * weighed at least twice on different days in the last 30 days, of (last - first) / days between them;
     * previousDailyGainKg is the 30 days before that. weeklyGain holds 8 weeks ending today, each the mean of
     * the per-weigh-in gain the cattle growth history shows (intake counts as the first weigh-in).
     */
    public record FarmSummary(int barnCount, long capacity, long occupancy, long attentionSevere, long attentionModerate,
            long unassignedCount, List<String> unassignedCodes, BigDecimal dailyGainKg, BigDecimal previousDailyGainKg,
            List<WeeklyGain> weeklyGain) { }

    /**
     * attention: active cattle in this barn with a MODERATE or SEVERE record in the window, worst first.
     * caseCount counts every health record in the window (MILD too) for cattle now in the barn.
     * averageWeightKg uses each animal's latest weigh-in, else its intake weight; lastWeighedAt ignores intake.
     * careDueToday counts today's unfinished care schedules for the barn or for cattle in it. layout is the barn setup;
     * occupiedSlots lists the slots active cattle stand in (empty for group housing).
     */
    public record BarnSummary(UUID id, String name, BarnStatus status, int capacity, long occupancy, String description,
            List<AttentionCattle> attention, long caseCount, long severeCaseCount, BigDecimal averageWeightKg,
            LocalDateTime lastWeighedAt, long careDueToday, BarnLayout layout, List<Integer> occupiedSlots,
            UUID lotId, boolean intakePending) {
        public BarnSummary(UUID id, String name, BarnStatus status, int capacity, long occupancy, String description,
                List<AttentionCattle> attention, long caseCount, long severeCaseCount, BigDecimal averageWeightKg,
                LocalDateTime lastWeighedAt, long careDueToday, BarnLayout layout) {
            this(id, name, status, capacity, occupancy, description, attention, caseCount, severeCaseCount, averageWeightKg,
                    lastWeighedAt, careDueToday, layout, List.of(), null, false);
        }
    }

    /** slotNo is null in group housing and for cattle without a barn; awaiting is true while owner decision or readings review is pending. */
    public record AttentionCattle(UUID cattleId, String code, Severity severity, Integer slotNo, boolean awaiting) {
        public AttentionCattle(UUID cattleId, String code, Severity severity, Integer slotNo) {
            this(cattleId, code, severity, slotNo, false);
        }

        public AttentionCattle(UUID cattleId, String code, Severity severity) {
            this(cattleId, code, severity, null, false);
        }
    }

    public record WeeklyGain(LocalDate weekStart, BigDecimal dailyGainKg) { }
}
