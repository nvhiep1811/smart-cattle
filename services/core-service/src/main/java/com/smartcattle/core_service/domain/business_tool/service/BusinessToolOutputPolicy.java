package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentReadTools;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

@Component
public final class BusinessToolOutputPolicy {
    private static final Set<String> CATTLE = Set.of("id", "code", "breed", "sex", "birthDate", "estimatedAgeMonths",
            "status", "barnId", "productionBatchId", "entryDate", "initialWeightKg", "initialHealthStatus");
    private static final Set<String> GROWTH = Set.of("id", "cattleId", "measuredAt", "weightKg", "adgKgPerDay");
    private final JsonMapper json;
    public BusinessToolOutputPolicy(JsonMapper json) { this.json = json; }
    public AgentReadTools.Result project(AgentReadTools.Result result) {
        if (result == null) throw unavailable();
        JsonNode data = json.valueToTree(result.data());
        if ("cattle.get".equals(result.toolName())) data = fields(data, CATTLE);
        else if ("cattle.list".equals(result.toolName()) || "cattle.growth".equals(result.toolName())) {
            if (!data.isObject() || !data.path("items").isArray() || data.path("items").size() > 10) throw unavailable();
            var projected = json.createArrayNode();
            Set<String> allowed = "cattle.list".equals(result.toolName()) ? CATTLE : GROWTH;
            for (JsonNode row : data.path("items")) projected.add(fields(row, allowed));
            ((ObjectNode) data).set("items", projected);
        }
        if (json.writeValueAsBytes(data).length > 65536) throw unavailable();
        return new AgentReadTools.Result(result.toolName(), result.reply(), data, result.sources());
    }
    private ObjectNode fields(JsonNode source, Set<String> allowed) {
        if (source == null || !source.isObject()) throw unavailable();
        ObjectNode projected = json.createObjectNode();
        for (String name : allowed) if (source.has(name)) projected.set(name, source.get(name));
        return projected;
    }
    private AppException unavailable() { return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Business tool result unavailable"); }
}
