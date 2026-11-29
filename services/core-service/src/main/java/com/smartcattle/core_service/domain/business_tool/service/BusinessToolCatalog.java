package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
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
import java.util.HashSet;

import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_ASSIGNEES_READ_SCOPE;
import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_READ_SCOPE;

/** Closed metadata registry. No reflection dispatch, controller export, LLM or execution callback. */
@Component
public final class BusinessToolCatalog {
    private final Map<String, Definition> reads = new LinkedHashMap<>();
    private final Map<String, Definition> writes = new LinkedHashMap<>();
    private final Map<String, String> writeCommands = new LinkedHashMap<>();
    private final Set<String> ownerApprovalWrites = new HashSet<>();
    private final JsonMapper json;
    public BusinessToolCatalog(JsonMapper json) {
        this.json = json;
        read("cattle.get", "Read an existing cattle profile without financial fields by resourceId or cattleCode", false, "ANIMAL_RESOURCE", "CATTLE_PROFILE");
        read("cattle.list", "Search cattle by code or breed; first ten rows", false, "SEARCH", "BOUNDED_PAGE");
        read("cattle.growth", "Read latest recorded growth measurements (newest first, up to ten rows) by resourceId or cattleCode", false, "ANIMAL_RESOURCE", "BOUNDED_PAGE");
        read("cattle.history", "Read the first ten intake, movement and growth events without private or financial fields by resourceId or cattleCode", false, "ANIMAL_RESOURCE", "BOUNDED_PAGE");
        read("barn.list", "Read barns; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("barn.get", "Read an existing barn", false, "RESOURCE", "BARN_PROFILE");
        read("production_batch.list", "Read production batches; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("production_batch.get", "Read an existing production batch", false, "RESOURCE", "BATCH_PROFILE");
        read("feeding.schedule.list", "Read up to ten visible feeding schedules or lot-calendar meals. Supply from and to together (YYYY-MM-DD, [from,to), up to seven days) for the lot calendar. Use id for feeding schedule detail only when sourceKind is FEEDING_SCHEDULE. WORK_TASK ids are for work detail (work_get in MCP); LOT_CALENDAR_ITEM has no usable id.", false, "OPTIONAL_PERIOD", "BOUNDED_PAGE");
        read("care.schedule.list", "Read up to ten visible care schedules or lot-calendar care tasks. Supply from and to together (YYYY-MM-DD, [from,to), up to seven days) for the lot calendar. Use id for care schedule detail only when sourceKind is CARE_SCHEDULE. WORK_TASK ids are for work detail (work_get in MCP); LOT_CALENDAR_ITEM has no usable id.", false, "OPTIONAL_PERIOD", "BOUNDED_PAGE");
        read("vaccination.schedule.list", "Read visible vaccination schedules; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("work.list", "Read visible assigned work; first ten rows", false, "EMPTY", "BOUNDED_PAGE");
        read("work.get", "Read one visible assigned work task", false, "RESOURCE", "WORK_PROFILE");
        read("work.availability", "Read an advisory staff availability snapshot for one exact window up to 24 hours; not a reservation or later-slot search", true, "TIME_WINDOW", "BOUNDED_PAGE");
        read("care.schedule.get", "Read one visible care schedule", false, "RESOURCE", "CARE_SCHEDULE_PROFILE");
        read("feeding.schedule.get", "Read one visible feeding schedule without feed prices", false, "RESOURCE", "FEEDING_SCHEDULE_PROFILE");
        read("vaccination.schedule.get", "Read one visible vaccination plan, not proof of physical vaccination", false, "RESOURCE", "VACCINATION_SCHEDULE_PROFILE");
        read("care.record.list", "Read recorded care observations; first ten rows, not clinical conclusions", false, "EMPTY", "BOUNDED_PAGE");
        read("care.record.get", "Read a recorded care observation without private notes", false, "RESOURCE", "CARE_RECORD_PROFILE");
        read("feeding.log.list", "Read feeding logs; first ten rows, without financial fields or private notes", false, "EMPTY", "BOUNDED_PAGE");
        read("feeding.log.get", "Read a feeding log without financial fields or private notes", false, "RESOURCE", "FEEDING_LOG_PROFILE");
        read("vaccination.record.list", "Read active vaccination records (newest first, up to ten rows), optionally filtered by one animal (resourceId or cattleCode) or farm-wide if omitted, without verification evidence", false, "OPTIONAL_ANIMAL", "BOUNDED_PAGE");
        read("vaccination.record.get", "Read a recorded vaccination, not evidence or verification", false, "RESOURCE", "VACCINATION_RECORD_PROFILE");
        read("herd.report", "Read a bounded current herd snapshot", true, "EMPTY", "BOUNDED_REPORT");
        read("feeding.report", "Read a bounded feeding report for [from,to)", true, "PERIOD", "BOUNDED_REPORT");
        read("health.report", "Read recorded health observations, not clinical conclusions", true, "PERIOD", "BOUNDED_REPORT");
        read("growth.report", "Read recorded growth for [from,to), optionally one same-farm cattle (resourceId or cattleCode); at most 366 days and ten measurements", true, "OPTIONAL_ANIMAL_PERIOD", "BOUNDED_REPORT");
        read("fcr.summary", "Read operational FCR for a historical batch window up to 366 days; missing evidence remains null with reasons", false, "RESOURCE_TIME_WINDOW", "FCR_SUMMARY");
        read("fattening.summary", "Read an owner-only composite batch fattening summary (headcount, FCR, feed conversion completeness, non-clinical health summary, and identified batch revenue/expenses) for a closed historical window up to 366 days", true, "RESOURCE_TIME_WINDOW", "FATTENING_SUMMARY");
        read("stock.list", "Read up to ten feed or medication inventory balances. Use optional search for item name. Reuse a TRACKED_STOCK row's id for detail or owner-only ledger. An owner-only INVENTORY_BALANCE row carries a catalog itemId, not evidence of a tracked record or ledger.", false, "OPTIONAL_SEARCH", "BOUNDED_PAGE");
        read("stock.get", "Read one tracked feed or medication inventory item by stock item UUID or catalog item UUID", false, "RESOURCE", "STOCK_ITEM_PROFILE");
        read("stock.ledger", "Read owner-only append-only physical stock movement ledger entries for one tracked item (newest first, up to ten rows)", true, "RESOURCE", "STOCK_LEDGER_PAGE");
        read("feed.type.list", "Look up up to ten active feed types in the connected farm by optional name search. Use id as feedTypeId and check the unit for feeding proposals. Ask the user to narrow ambiguous matches.", false, "OPTIONAL_SEARCH", "FEED_TYPE_LOOKUP");
        read("work.assignee.list", "Look up up to ten assignable members in the connected farm by optional display-name search. Use membershipId as assignedMembershipId. Ask the user to clarify ambiguous matches; this does not check availability or assign work.", true, "OPTIONAL_SEARCH", "WORK_ASSIGNEE_LOOKUP", MCP_ASSIGNEES_READ_SCOPE);
        write("work_task", WorkTaskDtos.CreateRequest.class, true, Set.of("title", "scheduledAt", "busyUntil", "dueAt", "priority", "assignedMembershipId"));
        write("feeding_schedule", FeedDtos.ScheduleRequest.class, true, Set.of("feedTypeId", "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "durationMinutes"));
        write("vaccination_schedule", VaccinationDtos.ScheduleRequest.class, true, Set.of("targetScope", "cattleIds", "vaccineName", "preventedDisease", "plannedDosage", "scheduledDate", "scheduledTime", "durationMinutes"));
        write("care_schedule", BusinessActionPayloads.CreateRequest.class, true, Set.of("taskContent", "scheduledAt", "priority", "durationMinutes"));
        write("sale_plan", SalePlanDtos.CreateRequest.class, true, Set.of("name", "expectedSaleDate", "items"));
        write("care_record", CareDtos.RecordRequest.class, false, Set.of("performedAt", "content", "result"));
        write("feeding_log", FeedDtos.LogRequest.class, false, Set.of("feedTypeId", "actualQuantity", "fedAt"));
        write("vaccination_record", VaccinationDtos.RecordRequest.class, false, Set.of("cattleId", "vaccineName", "dosage", "vaccinatedAt"));
        write("growth_record", CattleActionPayloads.Growth.class, false, Set.of("cattleId", "measuredAt", "weightKg"), false);
        write("cattle_movement", CattleActionPayloads.Movement.class, true, Set.of("cattleId", "toBarnId", "movedAt", "reason"), false);
    }
    public List<Definition> readDefinitions() { return List.copyOf(reads.values()); }
    /** Internal metadata only; publishing write tools remains gated on the approval workflow. */
    public List<Definition> writeDefinitions() { return List.copyOf(writes.values()); }
    public Definition read(String name) { return require(reads, name); }
    public String internalWrite(String name) { require(writes, name); return writeCommands.get(name); }
    public boolean supportsOwnerApproval(String name) { require(writes, name); return ownerApprovalWrites.contains(name); }
    public String externalWrite(String command) {
        return writeCommands.entrySet().stream().filter(entry -> entry.getValue().equals(command))
                .map(Map.Entry::getKey).findFirst().orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
    }

    private Definition require(Map<String, Definition> definitions, String name) {
        Definition result = name == null ? null : definitions.get(name);
        if (result == null) throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported business tool");
        return result;
    }
    private void read(String name, String description, boolean owner, String shape, String output) {
        read(name, description, owner, shape, output, MCP_READ_SCOPE);
    }
    private void read(String name, String description, boolean owner, String shape, String output, String scope) {
        Map<String, Object> cattleCodeSchema = Map.of("type", "string", "minLength", 1, "maxLength", 64);
        Map<String, Object> properties = switch (shape) {
            case "RESOURCE" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"));
            case "ANIMAL_RESOURCE" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"), "cattleCode", cattleCodeSchema);
            case "OPTIONAL_ANIMAL" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"), "cattleCode", cattleCodeSchema);
            case "SEARCH", "OPTIONAL_SEARCH" -> Map.of("search", Map.of("type", "string", "minLength", 1, "maxLength", 80));
            case "PERIOD", "OPTIONAL_PERIOD" -> Map.of("from", Map.of("type", "string", "format", "date"), "to", Map.of("type", "string", "format", "date"));
            case "OPTIONAL_RESOURCE_PERIOD" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"),
                    "from", Map.of("type", "string", "format", "date"), "to", Map.of("type", "string", "format", "date"));
            case "OPTIONAL_ANIMAL_PERIOD" -> Map.of("resourceId", Map.of("type", "string", "format", "uuid"),
                    "cattleCode", cattleCodeSchema,
                    "from", Map.of("type", "string", "format", "date"), "to", Map.of("type", "string", "format", "date"));
            case "TIME_WINDOW" -> timeProperties();
            case "RESOURCE_TIME_WINDOW" -> {
                Map<String, Object> window = new LinkedHashMap<>(timeProperties());
                window.put("resourceId", Map.of("type", "string", "format", "uuid"));
                yield window;
            }
            default -> Map.of();
        };
        List<String> required = switch (shape) {
            case "ANIMAL_RESOURCE", "OPTIONAL_ANIMAL", "OPTIONAL_SEARCH", "OPTIONAL_PERIOD" -> List.of();
            case "OPTIONAL_RESOURCE_PERIOD", "OPTIONAL_ANIMAL_PERIOD" -> List.of("from", "to");
            default -> properties.keySet().stream().sorted().toList();
        };
        Map<String, Object> schemaMap = new LinkedHashMap<>();
        schemaMap.put("type", "object");
        schemaMap.put("additionalProperties", false);
        schemaMap.put("properties", properties);
        schemaMap.put("required", required);
        if ("ANIMAL_RESOURCE".equals(shape)) {
            schemaMap.put("oneOf", List.of(
                    Map.of("required", List.of("resourceId")),
                    Map.of("required", List.of("cattleCode"))));
        }
        String schema = json.writeValueAsString(schemaMap);
        reads.put(name, new Definition(name, description, Mode.READ, scope, owner, schema, output));
    }
    private static Map<String, Object> timeProperties() {
        Map<String, Object> timestamp = Map.of("type", "string", "pattern", "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}$",
                "description", "Local business time YYYY-MM-DDTHH:mm:ss; no offset or timezone suffix");
        return Map.of("from", timestamp, "to", timestamp);
    }
    private void write(String resource, Class<?> requestType, boolean owner, Set<String> required) {
        write(resource, requestType, owner, required, true);
    }
    private void write(String resource, Class<?> requestType, boolean owner, Set<String> required, boolean delegated) {
        ObjectNode arguments = (ObjectNode) json.readTree(JsonSchemaGenerator.generateForType(requestType));
        // The generated schema is embedded as a subschema, not a separate schema resource.
        arguments.remove("$schema");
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
            // The proposal codec accepts the plan draft, not the commercial terms of the REST request.
            properties.retain("name", "expectedSaleDate", "selectionCriteria", "note", "items");
            ObjectNode item = (ObjectNode) properties.at("/items/items");
            item.put("additionalProperties", false);
            item.set("required", json.valueToTree(List.of("cattleId", "preparationStatus")));
        }
        // The Agent proposal parser intentionally excludes vaccination-session writes.
        if ("vaccination_record".equals(resource)) ((ObjectNode) arguments.path("properties")).remove("executionSessionId");
        String schema = json.writeValueAsString(Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("idempotencyKey", Map.of("type", "string", "format", "uuid"), "arguments", arguments,
                        "approvalMode", Map.of("type", "string", "enum", delegated ? List.of("SELF", "OWNER") : List.of("SELF"), "default", "SELF",
                                "description", delegated ? "OWNER requests approval by the current farm Owner; Worker planning requires OWNER"
                                        : "SELF only; the authenticated initiator must approve in SmartCattle")),
                "required", List.of("idempotencyKey", "arguments")));
        String name = resource + ".propose_create";
        writes.put(name, new Definition(name, proposalDescription(resource) + " Requires human approval in SmartCattle; does not execute.",
                Mode.PROPOSE, "mcp.propose", owner, schema, "PENDING_PROPOSAL_PREVIEW"));
        writeCommands.put(name, resource + ".create");
        if (delegated) ownerApprovalWrites.add(name);
    }

    private static String proposalDescription(String resource) {
        return switch (resource) {
            case "work_task" -> "Propose a work task for a resolved farm membership, using local planned, busy-until and due times.";
            case "feeding_schedule" -> "Propose a feeding plan, not a feeding log. Use a resolved feedTypeId and planned quantity, time, recurrence and duration.";
            case "vaccination_schedule" -> "Propose a vaccination plan for 1 to 20 resolved cattle IDs, with scheduled local date, time and duration. It does not record a vaccination.";
            case "care_schedule" -> "Propose a care schedule for exactly one resolved animal or barn. Supply the task, scheduled local time, priority and duration.";
            case "sale_plan" -> "Propose a sale plan for resolved cattle and their preparation status. This does not sell or remove cattle.";
            case "care_record" -> "Propose recording actual care already performed and its reported result, not scheduling future care.";
            case "feeding_log" -> "Propose recording actual feeding already performed, using a resolved feedTypeId, measured quantity and local time.";
            case "vaccination_record" -> "Propose recording a reported vaccination already performed; this does not verify field evidence.";
            case "growth_record" -> "Propose recording an actual weight measurement for one resolved animal at its local measurement time.";
            case "cattle_movement" -> "Propose recording movement of one resolved animal to a resolved destination barn; do not infer the destination.";
            default -> throw new IllegalArgumentException("Unreviewed proposal resource");
        };
    }
}
