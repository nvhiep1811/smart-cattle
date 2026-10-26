package com.smartcattle.core_service.domain.sync.journal;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchStatus;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** Offline field allowlists, excluding financial fields and live derived metrics. */
public final class SyncCoreProjections {
    private SyncCoreProjections() { }

    public record Cattle(UUID id, UUID farmId, String code, String breed, Sex sex,
            LocalDate birthDate, Integer estimatedAgeMonths, Status status, UUID barnId,
            UUID productionBatchId, String note, String source, LocalDate entryDate,
            BigDecimal initialWeightKg, String initialHealthStatus, Instant createdAt,
            Instant updatedAt) { }

    public record Barn(UUID id, UUID farmId, String name, int capacity, BarnStatus status,
            String description, Instant createdAt, Instant updatedAt) { }

    public record ProductionBatch(UUID id, UUID farmId, String name, LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, String note, Instant createdAt,
            Instant updatedAt) { }

    /** Farm binding is supplied by the SyncChange envelope, not inferred from a cattle ID. */
    public record Growth(UUID id, UUID cattleId, LocalDateTime measuredAt, BigDecimal weightKg,
            String note, Instant createdAt) { }
}
