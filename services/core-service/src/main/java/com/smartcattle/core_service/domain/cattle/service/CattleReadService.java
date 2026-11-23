package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleFilter;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.HistoryResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.HistoryType;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.IntakeResponse;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public read projections only; internal domain data, receipts and financial calculations stay complete. */
@Service @RequiredArgsConstructor @Transactional(readOnly = true)
public class CattleReadService {
    private final CattleService cattle;
    private final TenantAccessPolicy access;

    public CattleResponse get(UUID farm, UUID id) {
        var row = cattle.get(farm, id);
        return owner(farm) ? row : withoutPrice(row);
    }
    public PageResponse<CattleResponse> list(UUID farm, CattleFilter filter, int page, int size) {
        var result = cattle.list(farm, filter, page, size);
        return owner(farm) ? result : new PageResponse<>(result.items().stream().map(this::withoutPrice).toList(), result.page());
    }
    public PageResponse<HistoryResponse> history(UUID farm, UUID id, HistoryType type, int page, int size) {
        var result = cattle.history(farm, id, type, page, size);
        if (owner(farm)) return result;
        return new PageResponse<>(result.items().stream().map(row -> {
            if (!(row.details() instanceof IntakeResponse intake)) return row;
            return new HistoryResponse(row.id(), row.type(), row.occurredAt(), new IntakeResponse(intake.id(), intake.cattleId(),
                    intake.source(), intake.entryDate(), null, intake.initialWeightKg(), intake.initialHealthStatus(), intake.createdBy(), intake.createdAt()));
        }).toList(), result.page());
    }
    private boolean owner(UUID farm) { return access.require(farm, false).getFarmRole() == FarmRole.FARM_OWNER; }
    private CattleResponse withoutPrice(CattleResponse row) {
        return new CattleResponse(row.id(), row.farmId(), row.code(), row.breed(), row.sex(), row.birthDate(), row.estimatedAgeMonths(),
                row.status(), row.barnId(), row.productionBatchId(), row.note(), row.source(), row.entryDate(), null,
                row.initialWeightKg(), row.initialHealthStatus(), row.createdAt(), row.updatedAt(), row.deletedAt());
    }
}
