package com.smartcattle.core_service.domain.sync.journal;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjections.Barn;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjections.Cattle;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjections.Growth;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjections.ProductionBatch;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Internal mapping only; callers retain responsibility for authorization and transaction scope. */
@Component
public class SyncCoreProjectionMapper {
    public Cattle cattle(CattleResponse source) {
        Objects.requireNonNull(source, "source");
        if (source.deletedAt() != null) {
            throw new IllegalArgumentException("Deleted cattle require a sync tombstone");
        }
        return new Cattle(source.id(), source.farmId(), source.code(), source.breed(),
                source.sex(), source.birthDate(), source.estimatedAgeMonths(), source.status(),
                source.barnId(), source.productionBatchId(), source.note(), source.source(),
                source.entryDate(), source.initialWeightKg(), source.initialHealthStatus(),
                source.createdAt(), source.updatedAt());
    }

    public Barn barn(BarnResponse source) {
        Objects.requireNonNull(source, "source");
        return new Barn(source.id(), source.farmId(), source.name(), source.capacity(),
                source.status(), source.description(), source.createdAt(), source.updatedAt());
    }

    public ProductionBatch batch(BatchResponse source) {
        Objects.requireNonNull(source, "source");
        return new ProductionBatch(source.id(), source.farmId(), source.name(),
                source.startDate(), source.expectedEndDate(), source.status(), source.note(),
                source.createdAt(), source.updatedAt());
    }

    public Growth growth(GrowthResponse source) {
        Objects.requireNonNull(source, "source");
        return new Growth(source.id(), source.cattleId(), source.measuredAt(),
                source.weightKg(), source.note(), source.createdAt());
    }
}
