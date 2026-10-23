package com.smartcattle.core_service.domain.sync.journal;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchStatus;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SyncCoreProjectionMapperTest {
    private final SyncCoreProjectionMapper mapper = new SyncCoreProjectionMapper();
    private final UUID id = UUID.randomUUID();
    private final UUID farm = UUID.randomUUID();
    private final Instant audit = Instant.parse("2026-09-20T00:00:00Z");

    private CattleResponse cattle(Status status, Instant deletedAt) {
        return new CattleResponse(id, farm, "C01", "Angus", Sex.MALE, null, 12,
                status, null, null, "note", "intake", LocalDate.of(2026, 9, 1),
                new BigDecimal("987654321.00"), new BigDecimal("201.250"),
                "normal", audit, audit, deletedAt);
    }

    @Test void preservesCattleFieldsAndNullableAssociationsAcrossLifecycleStates() {
        for (Status status : Status.values()) {
            assertThat(mapper.cattle(cattle(status, null))).isEqualTo(new SyncCoreProjections.Cattle(
                    id, farm, "C01", "Angus", Sex.MALE, null, 12, status, null, null,
                    "note", "intake", LocalDate.of(2026, 9, 1), new BigDecimal("201.250"),
                    "normal", audit, audit));
        }
    }

    @Test void deletedCattleCannotBecomeAnUpsert() {
        assertThatThrownBy(() -> mapper.cattle(cattle(Status.ACTIVE, audit)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void preservesBarnWithZeroCapacityWithoutDerivedOccupancy() {
        var source = new BarnResponse(id, farm, "B1", 0, BarnStatus.INACTIVE, null, 999, audit, audit);
        assertThat(mapper.barn(source)).isEqualTo(new SyncCoreProjections.Barn(
                id, farm, "B1", 0, BarnStatus.INACTIVE, null, audit, audit));
    }

    @Test void preservesBatchWithOpenEndedDate() {
        var start = LocalDate.of(2026, 9, 1);
        var source = new BatchResponse(id, farm, "Batch1", start, null, BatchStatus.ACTIVE, null, audit, audit);
        assertThat(mapper.batch(source)).isEqualTo(new SyncCoreProjections.ProductionBatch(
                id, farm, "Batch1", start, null, BatchStatus.ACTIVE, null, audit, audit));
    }

    @Test void preservesBackdatedMeasurementAndDecimalScaleWithoutDerivedAdg() {
        var measured = LocalDateTime.of(2026, 9, 2, 8, 30);
        var source = new GrowthResponse(id, farm, measured, new BigDecimal("212.340"),
                new BigDecimal("1.234567"), "backdated", audit);
        assertThat(mapper.growth(source)).isEqualTo(new SyncCoreProjections.Growth(
                id, farm, measured, new BigDecimal("212.340"), "backdated", audit));
    }

    @Test void rejectsNullSourcesInsteadOfCreatingEmptyPayloads() {
        assertThatThrownBy(() -> mapper.cattle(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> mapper.barn(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> mapper.batch(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> mapper.growth(null)).isInstanceOf(NullPointerException.class);
    }
}
