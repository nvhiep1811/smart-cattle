package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleFilter;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.List;

@Component
@RequiredArgsConstructor
public class AgentReadTools {
    private final CattleService cattle;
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
            case "cattle.get" -> {
                UUID id = cattleId(intent);
                yield new Result("cattle.get", "Cattle record retrieved.", cattle.get(farmId, id));
            }
            case "cattle.list" -> {
                if (intent.cattleId() != null || intent.search() == null
                        || intent.search().isBlank() || intent.search().strip().length() > 80) {
                    throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle search");
                }
                String search = intent.search().strip();
                CattleFilter filter = new CattleFilter(null, search, null, null, null, null, null, null);
                yield new Result("cattle.list", "Cattle search completed.", cattle.list(farmId, filter, 0, 10));
            }
            case "cattle.growth" -> {
                UUID id = cattleId(intent);
                yield new Result("cattle.growth", "Growth records retrieved.", cattle.growth(farmId, id, 0, 10));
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
