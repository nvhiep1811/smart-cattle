package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleFilter;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.cattle.service.CattleReadService;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.HistoryResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.IntakeResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.MovementResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

@Component
@RequiredArgsConstructor
public class AgentReadTools {
    private final CattleService cattle;
    private final CattleReadService cattleReads;
    private final AgentOperationsReadTools operations;
    private final AgentFarmReportReadTools reports;
    private final AgentCatalogReadTools catalog;

    public record Result(String toolName, String reply, Object data, List<SourceRef> sources) {
        public Result(String toolName, String reply, Object data) {
            this(toolName, reply, data, List.of());
        }
    }

    public Result execute(UUID farmId, AgentIntent intent) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ
                || intent.toolName() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent tool request");
        }
        return switch (intent.toolName()) {
            case "cattle.history" -> {
                GeminiIntentDecoder.validateRead(intent);
                UUID id = cattleId(intent);
                var page = cattleReads.history(farmId, id, null, 0, 10);
                yield new Result(intent.toolName(), "First ten recorded cattle history events retrieved.",
                        new PageResponse<>(page.items().stream().map(this::history).toList(), page.page()),
                        List.of(new SourceRef("CATTLE", id)));
            }
            case "cattle.get" -> {
                UUID id = cattleId(intent);
                var record = cattle.get(farmId, id);
                yield new Result("cattle.get", "Cattle record retrieved.", record, List.of(new SourceRef("CATTLE", record.id())));
            }
            case "cattle.list" -> {
                if (intent.cattleId() != null || intent.search() == null
                        || intent.search().isBlank() || intent.search().strip().length() > 80) {
                    throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle search");
                }
                String search = intent.search().strip();
                CattleFilter filter = new CattleFilter(null, search, null, null, null, null, null, null);
                var page = cattle.list(farmId, filter, 0, 10);
                yield new Result("cattle.list", "Cattle search completed.", page,
                        page.items().stream().map(row -> new SourceRef("CATTLE", row.id())).toList());
            }
            case "cattle.growth" -> {
                UUID id = cattleId(intent);
                var page = cattle.growth(farmId, id, 0, 10);
                yield new Result("cattle.growth", "Growth records retrieved.", page,
                        page.items().stream().map(row -> new SourceRef("GROWTH_RECORD", row.id())).toList());
            }
            default -> {
                if (AgentCatalogReadTools.supports(intent.toolName())) {
                    yield catalog.execute(farmId, intent);
                }
                if (AgentOperationsReadTools.supports(intent.toolName())) {
                    yield operations.execute(farmId, intent);
                }
                if (AgentFarmReportReadTools.supports(intent.toolName())) {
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

    private static UUID cattleId(AgentIntent intent) {
        if (intent.cattleId() == null || intent.search() != null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
        }
        try {
            return UUID.fromString(intent.cattleId());
        } catch (IllegalArgumentException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
        }
    }
}
