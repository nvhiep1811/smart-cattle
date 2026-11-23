package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Slots of tie-stall and pen barns: numbered row by row from 1, so slot n sits in row (n - 1) / slotsPerRow.
 * Group housing has no slots.
 */
public final class BarnSlotDtos {
    private BarnSlotDtos() { }

    /**
     * GET /barns/{id}/slots: the barn and its active cattle, by slot (cattle without one last), then by code. isolated:
     * how many of them are kept apart (a barn not for isolation then shows "Đang cách ly").
     */
    public record BarnSlots(UUID id, String name, BarnStatus status, int capacity, long occupancy, BarnLayout layout,
            List<SlotCattle> cattle, long isolated) { }

    /**
     * latestWeightKg is the latest weigh-in, else the intake weight; lastWeighedAt ignores intake.
     * latestHealth is the most recent health record, whatever its age; lastSkinScan the most recent AI skin scan, whatever
     * its age (the index counts one of the last 30 days only). isolation: MOVED, IN_PLACE or BARN when the cow is kept
     * apart, else null. While the owner has not decided its latest readings (waiting): held, the readouts they hold, and
     * pending, those they say are not well (TEMPERATURE, WEIGHT, SKIN, SIGNS); both empty otherwise.
     */
    public record SlotCattle(UUID id, String code, String breed, Sex sex, Integer slotNo, BigDecimal latestWeightKg,
            LocalDateTime lastWeighedAt, LatestHealth latestHealth, HealthIndex healthIndex, SkinScan lastSkinScan,
            String isolation, List<String> pending, List<String> held, WaitingReadings waiting) { }

    /**
     * The cow's latest readings waiting for the owner's decision, whatever they say: what they saw is the cow's state
     * until then, the readouts named in held blinking (pending ones red). healthy: TRUE Khoẻ, FALSE showing signs, null
     * not assessed; signs: the signs seen, in words; the scan is the surest LSD photo of them, else the surest one. All
     * null fields are readings not taken.
     */
    public record WaitingReadings(UUID taskId, LocalDateTime measuredAt, BigDecimal temperature, BigDecimal weightKg,
            Boolean healthy, String signs, UUID scanId, String scanLabel, BigDecimal scanConfidence) { }

    public record LatestHealth(UUID id, Severity severity, LocalDateTime observedAt, String symptoms, BigDecimal temperature) { }

    public enum FactorKind { TEMPERATURE, DAILY_GAIN, HEALTH_CASES, VACCINATION, SKIN_SCAN }

    /** points is null when the farm has no data for this group; the group then stays out of the score. */
    public record HealthFactor(FactorKind kind, Integer points, int maxPoints) { }

    /**
     * Health index 0–100 from five groups (temperature 25, daily gain 25, health cases 20, vaccination 15,
     * skin scan 15), scaled over the groups with data. The readouts are the facts each group was scored on;
     * each is null without data (cases is never null: no case in the window is a fact).
     * This is an experimental heuristic, not a veterinary assessment. See assessment for evidence coverage.
     */
    public record HealthIndex(Integer score, List<HealthFactor> factors, Temperature temperature, DailyGain dailyGain,
            Cases cases, Vaccination vaccination, SkinScan skinScan, HealthIndexAssessment assessment) { }

    /**
     * Counts describe groups, not diagnostic confidence. No recorded case can receive heuristic points
     * without being a recorded observation; this distinction prevents a score of 100 from implying complete data.
     * noticeCode is stable for client-side translation. Thresholds have not been clinically validated.
     */
    public record HealthIndexAssessment(boolean experimental, String rulesVersion, int recordedFactorCount,
            int scoredFactorCount, int totalFactorCount, String noticeCode) { }

    /** Latest recorded temperature in the last 14 days. */
    public record Temperature(BigDecimal celsius, LocalDateTime observedAt) { }

    /** First and last weigh-in on different days in the last 30 days: (last − first) / days. */
    public record DailyGain(BigDecimal kgPerDay, BigDecimal gainKg, int days) { }

    /** Worst health record in the last 14 days and its symptoms; all null without one. */
    public record Cases(Severity worst, String symptoms, LocalDateTime observedAt) { }

    /** overdue: pending doses whose schedule date has passed; next: the earliest pending dose from today. */
    public record Vaccination(int overdue, String nextVaccine, LocalDate nextDate, String lastVaccine, LocalDateTime lastVaccinatedAt) { }

    /** Latest AI skin scan in the last 30 days; label is LSD or HEALTHY, confidence in percent. */
    /**
     * The latest scan: its id and where it was taken (DIAGNOSIS, read at /diagnoses/{id}/image; INTAKE, at
     * /intake-scans/{id}/image), and the work whose photo set it belongs to: the "Cập nhật thông số" (DIAGNOSIS) or the
     * intake (INTAKE); null for a scan sent on its own before readings held them.
     */
    public record SkinScan(String label, String diseaseName, BigDecimal confidence, Instant analyzedAt, UUID id, String source,
                           UUID workTaskId) { }
}
