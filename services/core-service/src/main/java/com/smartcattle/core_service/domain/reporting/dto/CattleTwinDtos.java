package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Location;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Region;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Side;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** One read with everything the cow's digital-twin page shows. Times without offset are business-local. */
public final class CattleTwinDtos {
    private CattleTwinDtos() { }

    public record CattleTwin(UUID id, String code, String breed, Sex sex, Integer ageMonths, String status,
                             BarnRef barn, Integer slotNo, Intake intake, Integer daysOnFarm,
                             UUID previousId, UUID nextId, HealthIndex healthIndex,
                             List<Reading> temperatures, List<Weight> weights, int weighIns, Gain gain, Feed feed,
                             List<Scan> scans, List<Lesion> lesions, boolean following, List<Case> cases,
                             Vaccinations vaccinations, List<Upcoming> upcoming, List<Work> works,
                             String isolation, List<String> pending, List<String> held,
                             com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.WaitingReadings waiting) { }

    /** Other work a worker did for this cow on their own ("Việc khác"), accepted by the owner: what, when, who. */
    public record Work(UUID taskId, String title, String note, java.time.LocalDateTime doneAt, String doneBy) { }

    public record BarnRef(UUID id, String name, String purpose) { }

    public record Intake(LocalDate entryDate, BigDecimal weightKg, String source) { }

    /** Latest first, at most four. */
    public record Reading(BigDecimal celsius, LocalDateTime observedAt) { }

    /** Intake weight first, then every weigh-in, oldest first. */
    public record Weight(LocalDateTime measuredAt, BigDecimal weightKg) { }

    /** 30-day gain of this animal, the farm target and the barn's average over its animals with a gain. */
    public record Gain(BigDecimal kgPerDay, BigDecimal targetKgPerDay, BigDecimal barnAverageKgPerDay) { }

    /**
     * The barn's last 7 days of feed per head (active cattle now in the barn); days without a log are 0.
     * If any active log lacks kilograms, its day and the weekly average are null, not partial totals.
     * {@code complete} describes kilogram coverage of logged feed, not whether feeding was logged every day.
     */
    public record Feed(int headcount, BigDecimal averageKgPerHead, List<FeedDay> days, boolean complete) {
        public Feed(int headcount, BigDecimal averageKgPerHead, List<FeedDay> days) {
            this(headcount, averageKgPerHead, days, averageKgPerHead != null && days.stream().allMatch(FeedDay::complete));
        }
    }

    /** {@code kgPerHead} is null and {@code complete} is false if any active log lacks kilograms. */
    public record FeedDay(LocalDate date, BigDecimal kgPerHead, boolean complete) {
        public FeedDay(LocalDate date, BigDecimal kgPerHead) {
            this(date, kgPerHead, kgPerHead != null);
        }
    }

    /** A saved AI skin scan; {@code note} is what the worker typed, {@code location} where it was taken. */
    public record Scan(UUID id, String label, String diseaseName, BigDecimal confidence, Instant analyzedAt,
                       String note, String recordedBy, Location location) { }

    /**
     * Scans placed on the same side and body region form one lesion; numbered from the most recently scanned.
     * {@code x}, {@code y} are those of the latest scan.
     */
    public record Lesion(int number, Side side, Region region, int scanCount, UUID latestScanId, Instant latestAt,
                         String label, BigDecimal confidence, String recordedBy, BigDecimal x, BigDecimal y) { }

    public record Case(UUID id, LocalDateTime observedAt, String symptoms, Severity severity, BigDecimal temperature,
                       String followUp, String note, String recordedBy, List<Treatment> treatments) { }

    public record Treatment(String medicationName, String dosage, LocalDateTime startedAt, LocalDateTime endedAt,
                            String result, BigDecimal costAmount) { }

    public record Vaccinations(List<Given> given, List<Due> due) { }

    public record Given(String vaccineName, LocalDateTime vaccinatedAt) { }

    public record Due(String vaccineName, LocalDate scheduledDate) { }

    public enum UpcomingKind { CARE, SALE }

    /** Planned care for the animal or its barn from now on, and sale plans it is in; soonest first. */
    public record Upcoming(UpcomingKind kind, String title, LocalDateTime at, String priority,
                           BigDecimal expectedWeightKg) { }
}
