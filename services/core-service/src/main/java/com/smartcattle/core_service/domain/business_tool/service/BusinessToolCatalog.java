package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Mode;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Closed metadata registry. No reflection dispatch, controller export, LLM or execution callback. */
@Component
public final class BusinessToolCatalog {
    private final Map<String, Definition> reads = new LinkedHashMap<>();
    private final Map<String, Definition> writes = new LinkedHashMap<>();
    private final Map<String, String> writeCommands = new LinkedHashMap<>();
    private final JsonMapper json;
    public BusinessToolCatalog(JsonMapper json) {
        this.json = json;
        read("cattle.get", "Read an existing cattle profile without financial fields", false, "RESOURCE", "CATTLE_PROFILE");
        read("cattle.list", "Search cattle by code or breed; first ten rows", false, "SEARCH", "BOUNDED_PAGE");
        read("cattle.growth", "Read recorded growth measurements; first ten rows", false, "RESOURCE", "BOUNDED_PAGE");
        read("barn.list", "Read barns; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("barn.get", "Read an existing barn", false, "RESOURCE", "BARN_PROFILE");
        read("production_batch.list", "Read production batches; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("production_batch.get", "Read an existing production batch", false, "RESOURCE", "BATCH_PROFILE");
        read("feeding.schedule.list", "Read visible feeding schedules; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("care.schedule.list", "Read visible care schedules; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("vaccination.schedule.list", "Read visible vaccination schedules; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("work.list", "Read visible assigned work; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("herd.report", "Read a bounded current herd snapshot", true, "EMPTY", "BOUNDED_REPORT");
        read("feeding.report", "Read a bounded feeding report for [from,to)", true, "PERIOD", "BOUNDED_REPORT");
        read("health.report", "Read recorded health observations, not clinical conclusions", true, "PERIOD", "BOUNDED_REPORT");
        write("work_task", WorkTaskDtos.CreateRequest.class, true, Set.of("title", "scheduledAt", "busyUntil", "dueAt", "priority", "assignedMembershipId"));
        write("feeding_schedule", FeedDtos.ScheduleRequest.class, true, Set.of("feedTypeId", "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "durationMinutes"));
        write("vaccination_schedule", VaccinationDtos.ScheduleRequest.class, true, Set.of("targetScope", "cattleIds", "vaccineName", "preventedDisease", "plannedDosage", "scheduledDate", "scheduledTime", "durationMinutes"));
        write("care_schedule", AgentActionProposalDtos.CreateRequest.class, true, Set.of("taskContent", "scheduledAt", "priority", "durationMinutes"));
        write("sale_plan", SalePlanDtos.CreateRequest.class, true, Set.of("name", "expectedSaleDate", "items"));
        write("care_record", CareDtos.RecordRequest.class, false, Set.of("performedAt", "content", "result"));
        write("feeding_log", FeedDtos.LogRequest.class, false, Set.of("feedTypeId", "actualQuantity", "fedAt"));
        write("vaccination_record", VaccinationDtos.RecordRequest.class, false, Set.of("cattleId", "vaccineName", "dosage", "vaccinatedAt"));
    }
    public List<Definition> readDefinitions() { return List.copyOf(reads.values()); }
    /** Internal metadata only; publishing write tools remains gated on the approval workflow. */
    public List<Definition> writeDefinitions() { return List.copyOf(writes.values()); }
    public Definition read(String name) { return require(reads, name); }
    public String internalWrite(String name) { require(writes, name); return writeCommands.get(name); }

    private Definition require(Map<String, Definition> definitions, String name) {
        Definition result = name == null ? null : definitions.get(name);
        if (result == null) throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported business tool");
        return result;
    }
    private void read(String name, String description, boolean owner, String shape, String output) {
        Map<String, Object> properties = switch (shape) {
            case "RESOURCE" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"));
            case "SEARCH" -> Map.of("search", Map.of("type", "string", "minLength", 1, "maxLength", 80));
            case "PERIOD" -> Map.of("from", Map.of("type", "string", "format", "date"), "to", Map.of("type", "string", "format", "date"));
            default -> Map.of();
        };
        String schema = json.writeValueAsString(Map.of("type", "object", "additionalProperties", false,
                "properties", properties, "required", properties.keySet().stream().sorted().toList()));
        reads.put(name, new Definition(name, description, Mode.READ, "mcp.read", owner, schema, output));
    }
    private void write(String resource, Class<?> requestType, boolean owner, Set<String> required) {
        ObjectNode arguments = (ObjectNode) json.readTree(JsonSchemaGenerator.generateForType(requestType));
        arguments.put("additionalProperties", false);
        arguments.set("required", json.valueToTree(required.stream().sorted().toList()));
        ObjectNode properties = (ObjectNode) arguments.path("properties");
        if (Set.of("feeding_schedule", "care_schedule", "vaccination_schedule").contains(resource)) {
            properties.set("durationMinutes", json.valueToTree(Map.of("type", "integer", "minimum", 1, "maximum", 1440)));
        }
        if ("vaccination_schedule".equals(resource)) {
            properties.set("targetScope", json.valueToTree(Map.of("type", "string", "const", "CATTLE")));
            ObjectNode cattleIds = (ObjectNode) properties.path("cattleIds");
            cattleIds.put("minItems", 1).put("maxItems", 20).put("uniqueItems", true);
            properties.set("barnId", json.valueToTree(Map.of("type", "null")));
            properties.set("status", json.valueToTree(Map.of("type", "null")));
        }
        if ("sale_plan".equals(resource)) {
            ObjectNode item = (ObjectNode) properties.at("/items/items");
            item.put("additionalProperties", false);
            item.set("required", json.valueToTree(List.of("cattleId", "preparationStatus")));
        }
        // The Agent proposal parser intentionally excludes vaccination-session writes.
        if ("vaccination_record".equals(resource)) ((ObjectNode) arguments.path("properties")).remove("executionSessionId");
        String schema = json.writeValueAsString(Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("idempotencyKey", Map.of("type", "string", "format", "uuid"), "arguments", arguments),
                "required", List.of("idempotencyKey", "arguments")));
        String name = resource + ".propose_create";
        writes.put(name, new Definition(name, "Propose creation only; authenticated human approval is required",
                Mode.PROPOSE, "mcp.propose", owner, schema, "PENDING_PROPOSAL_PREVIEW"));
        writeCommands.put(name, resource + ".create");
    }
}
