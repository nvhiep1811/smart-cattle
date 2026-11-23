package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleFilter;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.cattle.service.CattleReadService;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.HistoryResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.IntakeResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.MovementResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.ToolQuery;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

@Component
public class BusinessReadService implements BusinessReadOperations {
    private final CattleService cattle;
    private final CattleReadService cattleReads;
    private final OperationsReadTools operations;
    private final FarmReportReadTools reports;
    private final CatalogReadTools catalog;
    private final CattleCodeLookup cattleCodes;

    public BusinessReadService(CattleService cattle, CattleReadService cattleReads, OperationsReadTools operations,
                               FarmReportReadTools reports, CatalogReadTools catalog) {
        this(cattle, cattleReads, operations, reports, catalog, null);
    }

    @Autowired
    public BusinessReadService(CattleService cattle, CattleReadService cattleReads, OperationsReadTools operations,
                               FarmReportReadTools reports, CatalogReadTools catalog, CattleCodeLookup cattleCodes) {
        this.cattle = cattle;
        this.cattleReads = cattleReads;
        this.operations = operations;
        this.reports = reports;
        this.catalog = catalog;
        this.cattleCodes = cattleCodes;
    }

    @Override
    public Result read(UUID farmId, ToolQuery query) {
        return execute(farmId, query == null ? null : query.arguments());
    }

    private Result execute(UUID farmId, ReadArguments intent) {
        if (farmId == null || intent == null
                || intent.toolName() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent tool request");
        }
        return switch (intent.toolName()) {
            case "cattle.history" -> {
                ToolQueryPolicy.validateRead(intent);
                UUID id = CattleReadIdentifiers.require(cattleCodes, farmId, intent);
                var page = cattleReads.history(farmId, id, null, 0, 10);
                yield new Result(intent.toolName(), "First ten recorded cattle history events retrieved.",
                        new PageResponse<>(page.items().stream().map(this::history).toList(), page.page()),
                        List.of(new SourceRef("CATTLE", id)));
            }
            case "cattle.get" -> {
                UUID id = CattleReadIdentifiers.require(cattleCodes, farmId, intent);
                // The same role-aware read as REST: a worker never sees purchase prices.
                var record = cattleReads.get(farmId, id);
                yield new Result("cattle.get", "Cattle record retrieved.", record, List.of(new SourceRef("CATTLE", record.id())));
            }
            case "cattle.list" -> {
                if (intent.resourceId() != null || intent.cattleCode() != null || intent.search() == null
                        || intent.search().isBlank() || intent.search().strip().length() > 80) {
                    throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle search");
                }
                String search = intent.search().strip();
                CattleFilter filter = new CattleFilter(null, search, null, null, null, null, null, null);
                var page = cattleReads.list(farmId, filter, 0, 10);
                yield new Result("cattle.list", "Cattle search completed.", page,
                        page.items().stream().map(row -> new SourceRef("CATTLE", row.id())).toList());
            }
            case "cattle.growth" -> {
                UUID id = CattleReadIdentifiers.require(cattleCodes, farmId, intent);
                var page = cattle.latestGrowth(farmId, id, 0, 10);
                yield new Result("cattle.growth", "Latest growth records retrieved.", page,
                        page.items().stream().map(row -> new SourceRef("GROWTH_RECORD", row.id())).toList());
            }
            default -> {
                if (CatalogReadTools.supports(intent.toolName())) {
                    yield catalog.execute(farmId, intent);
                }
                if (OperationsReadTools.supports(intent.toolName())) {
                    yield operations.execute(farmId, intent);
                }
                if (FarmReportReadTools.supports(intent.toolName())) {
                    yield reports.execute(farmId, intent);
                }
                throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported agent tool");
            }
        };
    }

    private Map<String, Object> history(HistoryResponse row) {
        Map<String, Object> details = new LinkedHashMap<>();
        switch (row.type()) {
            case INTAKE -> {
                if (!(row.details() instanceof IntakeResponse intake)) throw invalidHistory();
                details.put("entryDate", intake.entryDate());
                details.put("initialWeightKg", intake.initialWeightKg());
            }
            case MOVEMENT -> {
                if (!(row.details() instanceof MovementResponse movement)) throw invalidHistory();
                details.put("fromBarnId", movement.fromBarnId());
                details.put("toBarnId", movement.toBarnId());
                details.put("movedAt", movement.movedAt());
            }
            case GROWTH -> {
                if (!(row.details() instanceof GrowthResponse growth)) throw invalidHistory();
                details.put("measuredAt", growth.measuredAt());
                details.put("weightKg", growth.weightKg());
                details.put("adgKgPerDay", growth.adgKgPerDay());
            }
        }
        return Map.of("id", row.id(), "type", row.type(), "occurredAt", row.occurredAt(), "details", details);
    }

    private static AppException invalidHistory() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Cattle history result unavailable");
    }
}
