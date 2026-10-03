package com.smartcattle.core_service.domain.catalog.dto;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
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

    /** PUT /cattle/{id}/slot: move an animal to another free slot of its own barn. */
    public record SlotRequest(@NotNull @Min(1) Integer slotNo) { }

    public record SlotAssignment(UUID cattleId, UUID barnId, Integer slotNo) { }

    /** GET /barns/{id}/slots: the barn and its active cattle, by slot (cattle without one last), then by code. */
    public record BarnSlots(UUID id, String name, BarnStatus status, int capacity, long occupancy, BarnLayout layout,
            List<SlotCattle> cattle) { }

    /**
     * latestWeightKg is the latest weigh-in, else the intake weight; lastWeighedAt ignores intake.
     * latestHealth is the most recent health record, whatever its age.
     */
    public record SlotCattle(UUID id, String code, String breed, Sex sex, Integer slotNo, BigDecimal latestWeightKg,
            LocalDateTime lastWeighedAt, LatestHealth latestHealth, HealthIndex healthIndex) { }

    public record LatestHealth(UUID id, Severity severity, LocalDateTime observedAt, String symptoms, BigDecimal temperature) { }

    public enum FactorKind { TEMPERATURE, DAILY_GAIN, HEALTH_CASES, VACCINATION, SKIN_SCAN }

    /** points is null when the farm has no data for this group; the group then stays out of the score. */
    public record HealthFactor(FactorKind kind, Integer points, int maxPoints) { }

    /**
     * Health index 0–100 from five groups (temperature 25, daily gain 25, health cases 20, vaccination 15,
     * skin scan 15), scaled over the groups with data. The readouts are the facts each group was scored on;
     * each is null without data (cases is never null: no case in the window is a fact).
     */
    public record HealthIndex(Integer score, List<HealthFactor> factors, Temperature temperature, DailyGain dailyGain,
            Cases cases, Vaccination vaccination, SkinScan skinScan) { }

    /** Latest recorded temperature in the last 14 days. */
    public record Temperature(BigDecimal celsius, LocalDateTime observedAt) { }

    /** First and last weigh-in on different days in the last 30 days: (last − first) / days. */
    public record DailyGain(BigDecimal kgPerDay, BigDecimal gainKg, int days) { }

    /** Worst health record in the last 14 days and its symptoms; all null without one. */
    public record Cases(Severity worst, String symptoms, LocalDateTime observedAt) { }

    /** overdue: pending doses whose schedule date has passed; next: the earliest pending dose from today. */
    public record Vaccination(int overdue, String nextVaccine, LocalDate nextDate, String lastVaccine, LocalDateTime lastVaccinatedAt) { }

    /** Latest AI skin scan in the last 30 days; label is LSD or HEALTHY, confidence in percent. */
    public record SkinScan(String label, String diseaseName, BigDecimal confidence, Instant analyzedAt) { }
}
