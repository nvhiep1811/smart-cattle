package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.catalog.service.CatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AgentCatalogReadTools {
    private static final Set<String> TOOLS = Set.of("barn.list", "barn.get", "production_batch.list", "production_batch.get");
    private final CatalogService catalog;

    public static boolean supports(String toolName) { return toolName != null && TOOLS.contains(toolName); }

    public AgentReadTools.Result execute(UUID farmId, AgentIntent intent) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ || !supports(intent.toolName())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid catalog read");
        }
        GeminiIntentDecoder.validateRead(intent);
        return switch (intent.toolName()) {
            case "barn.get" -> {
                var row = catalog.barn(farmId, UUID.fromString(intent.resourceId()));
                yield new AgentReadTools.Result(intent.toolName(), "Barn retrieved.", barn(row), List.of(new SourceRef("BARN", row.id())));
            }
            case "production_batch.get" -> {
                var row = catalog.batch(farmId, UUID.fromString(intent.resourceId()));
                yield new AgentReadTools.Result(intent.toolName(), "Production batch retrieved.", batch(row), List.of(new SourceRef("PRODUCTION_BATCH", row.id())));
            }
            case "barn.list" -> {
                var page = catalog.barns(farmId, 0, 10);
                yield new AgentReadTools.Result(intent.toolName(), "Barns retrieved (first page).",
                        new PageResponse<>(page.items().stream().limit(10).map(AgentCatalogReadTools::barn).toList(), page.page()),
                        page.items().stream().limit(10).map(r -> new SourceRef("BARN", r.id())).toList());
            }
            case "production_batch.list" -> {
                var page = catalog.batches(farmId, 0, 10);
                yield new AgentReadTools.Result(intent.toolName(), "Production batches retrieved (first page).",
                        new PageResponse<>(page.items().stream().limit(10).map(AgentCatalogReadTools::batch).toList(), page.page()),
                        page.items().stream().limit(10).map(r -> new SourceRef("PRODUCTION_BATCH", r.id())).toList());
            }
            default -> throw new AppException(ErrorCode.INVALID_INPUT);
        };
    }

    private static Map<String, Object> barn(BarnResponse row) {
        return Map.of("id", row.id(), "name", row.name(), "capacity", row.capacity(), "status", row.status(), "occupancy", row.occupancy());
    }

    private static Map<String, Object> batch(BatchResponse row) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", row.id());
        value.put("name", row.name());
        value.put("startDate", row.startDate());
        value.put("expectedEndDate", row.expectedEndDate());
        value.put("status", row.status());
        return value;
    }
}
