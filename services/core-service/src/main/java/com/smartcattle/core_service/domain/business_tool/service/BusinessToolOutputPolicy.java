package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

@Component
public final class BusinessToolOutputPolicy implements BusinessReadProjection {
    private static final Set<String> CATTLE = Set.of("id", "code", "breed", "sex", "birthDate", "estimatedAgeMonths",
            "status", "barnId", "productionBatchId", "entryDate", "initialWeightKg", "initialHealthStatus");
    private static final Set<String> GROWTH = Set.of("id", "cattleId", "measuredAt", "weightKg", "adgKgPerDay");
    private static final Set<String> CARE_RECORD = Set.of("id", "barnId", "cattleId", "scheduleId", "performedAt", "content", "result",
            "recordStatus", "recordVersion", "updatedAt");
    private static final Set<String> FEED_LOG = Set.of("id", "barnId", "productionBatchId", "feedTypeId", "scheduleId", "fedAt", "quantity", "unit", "status");
    private static final Set<String> VACCINATION_RECORD = Set.of("id", "cattleId", "scheduleId", "vaccineName", "dosage", "vaccinatedAt",
            "recordStatus", "recordVersion", "updatedAt");
    private final JsonMapper json;
    public BusinessToolOutputPolicy(JsonMapper json) { this.json = json; }
    public BusinessReadOperations.Result project(BusinessReadOperations.Result result) {
        if (result == null) throw unavailable();
        JsonNode data = json.valueToTree(result.data());
        Set<String> allowed = switch (result.toolName()) {
            case "cattle.get", "cattle.list" -> CATTLE;
            case "cattle.growth" -> GROWTH;
            case "care.record.get", "care.record.list" -> CARE_RECORD;
            case "feeding.log.get", "feeding.log.list" -> FEED_LOG;
            case "vaccination.record.get", "vaccination.record.list" -> VACCINATION_RECORD;
            default -> null;
        };
        if (allowed != null) {
            if (result.toolName().endsWith(".list") || "cattle.growth".equals(result.toolName())) {
                if (!data.isObject() || !data.path("items").isArray() || data.path("items").size() > 10) throw unavailable();
                var projected = json.createArrayNode();
                for (JsonNode row : data.path("items")) projected.add(fields(row, allowed));
                ((ObjectNode) data).set("items", projected);
            } else data = fields(data, allowed);
        }
        if (json.writeValueAsBytes(data).length > 65536) throw unavailable();
        // Crosses both Jackson 3 HTTP and Jackson 2 receipt/history boundaries: expose plain values, not a mapper-specific tree.
        return new BusinessReadOperations.Result(result.toolName(), result.reply(), json.convertValue(data, Object.class), result.sources());
    }
    private ObjectNode fields(JsonNode source, Set<String> allowed) {
        if (source == null || !source.isObject()) throw unavailable();
        ObjectNode projected = json.createObjectNode();
        for (String name : allowed) if (source.has(name)) projected.set(name, source.get(name));
        return projected;
    }
    private AppException unavailable() { return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Business tool result unavailable"); }
}
