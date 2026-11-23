package com.smartcattle.core_service.domain.agent.planning;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
public class GeminiActionDraftDecoder {
    private static final Set<String> PROPOSE_KEYS = Set.of("cattleCode", "taskContent", "scheduledAt", "priority", "durationMinutes");
    private static final Set<String> WORK_TASK_KEYS = Set.of("title", "description", "scheduledAt",
            "dueAt", "priority", "assignedMembershipId", "busyUntil");
    private static final Set<String> FEEDING_KEYS = Set.of("barnId", "productionBatchId", "feedTypeId",
            "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "assignedMembershipId", "durationMinutes");
    private static final Set<String> VACCINATION_KEYS = Set.of("targetScope", "cattleIds", "vaccineName",
            "preventedDisease", "plannedDosage", "scheduledDate", "assignedMembershipId", "scheduledTime", "durationMinutes");
    private static final Set<String> SALE_PLAN_KEYS = Set.of("name", "expectedSaleDate",
            "selectionCriteria", "note", "items");
    private static final Set<String> SALE_ITEM_KEYS = Set.of("cattleId", "expectedWeightKg",
            "expectedPricePerKg", "preparationStatus", "note");
    private static final Set<String> CARE_RECORD_KEYS = Set.of("barnId", "cattleId", "scheduleId",
            "performedAt", "content", "result", "note");
    private static final Set<String> FEEDING_LOG_KEYS = Set.of("barnId", "productionBatchId", "feedTypeId",
            "scheduleId", "occurrenceAt", "actualQuantity", "fedAt", "note");
    private static final Set<String> VACCINATION_RECORD_KEYS = Set.of("cattleId", "scheduleId", "targetId",
            "vaccineName", "dosage", "vaccinatedAt", "vaccineLot", "reaction", "note");
    private static final Set<String> NO_ACTION_KEYS = Set.of("reason", "missingField");
    private static final Set<String> CALL_PART_KEYS = Set.of("functionCall", "thoughtSignature");
    private static final Set<String> CALL_KEYS = Set.of("id", "name", "args");
    private static final Set<String> THOUGHT_PART_KEYS = Set.of("thought", "text", "thoughtSignature");
    private final ObjectMapper strictJson = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public AgentActionDraftChoice decode(String responseBody) {
        if (responseBody == null || responseBody.getBytes(StandardCharsets.UTF_8).length > 32768) throw invalid();
        try {
            JsonNode root = strictJson.readTree(responseBody);
            if (root == null || !root.isObject()) throw invalid();
            JsonNode candidates = root.path("candidates");
            if (!candidates.isArray() || candidates.size() != 1) throw invalid();
            if (!"STOP".equals(candidates.get(0).path("finishReason").textValue())) throw invalid();
            JsonNode parts = candidates.get(0).path("content").path("parts");
            if (!parts.isArray() || parts.isEmpty()) throw invalid();
            JsonNode call = null;
            for (JsonNode part : parts) {
                if (!part.isObject()) throw invalid();
                if (part.path("thought").isBoolean() && part.path("thought").booleanValue()) {
                    if (part.has("functionCall")) throw invalid();
                    keys(part, THOUGHT_PART_KEYS);
                    continue;
                }
                if (call != null || !part.has("functionCall") || part.has("text")) throw invalid();
                keys(part, CALL_PART_KEYS);
                call = part.path("functionCall");
            }
            if (call == null || !call.isObject()) throw invalid();
            keys(call, CALL_KEYS);
            // Provider correlation metadata is never a proposal ID or permission to execute.
            if (call.has("id")) requiredText(call, "id", 1024);
            String name = requiredText(call, "name", 128);
            JsonNode args = call.path("args");
            if (!args.isObject()) throw invalid();
            return decodeFunction(name, args);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    public AgentActionDraftChoice decodeFunction(String name, String arguments) {
        if (name == null || arguments == null || arguments.getBytes(StandardCharsets.UTF_8).length > 32768) throw invalid();
        try { return decodeFunction(name, strictJson.readTree(arguments)); }
        catch (JsonProcessingException | IllegalArgumentException error) { throw invalid(); }
    }

    private AgentActionDraftChoice decodeFunction(String name, JsonNode args) {
        if (args == null || !args.isObject()) throw invalid();
            return switch (name) {
                case "propose_care_schedule" -> proposal(args);
                case "propose_work_task" -> workTask(args);
                case "propose_feeding_schedule" -> feedingSchedule(args);
                case "propose_vaccination_schedule" -> vaccinationSchedule(args);
                case "propose_sale_plan" -> salePlan(args);
                case "propose_care_record" -> careRecord(args);
                case "propose_feeding_log" -> feedingLog(args);
                case "propose_vaccination_record" -> vaccinationRecord(args);
                case "propose_growth_record" -> cattleActual(args, false);
                case "propose_cattle_movement" -> cattleActual(args, true);
                case "no_action" -> noAction(args);
                default -> throw invalid();
            };
    }

    private AgentActionDraftChoice.ProposeTyped cattleActual(JsonNode args, boolean movement) {
        keys(args, movement ? Set.of("cattleId", "toBarnId", "movedAt", "reason")
                : Set.of("cattleId", "measuredAt", "weightKg", "note"));
        requiredText(args, "cattleId", 36);
        if (movement) {
            requiredText(args, "toBarnId", 36); requiredText(args, "movedAt", 40); requiredText(args, "reason", 1000);
        } else {
            requiredText(args, "measuredAt", 40); optionalText(args, "note", 1000);
            if (!args.path("weightKg").isNumber()) throw invalid();
        }
        return new AgentActionDraftChoice.ProposeTyped(movement ? "cattle_movement.create" : "growth_record.create", args.deepCopy());
    }

    private AgentActionDraftChoice.Propose proposal(JsonNode args) {
        keys(args, PROPOSE_KEYS);
        String code = requiredText(args, "cattleCode", 100);
        String task = requiredText(args, "taskContent", 2000);
        String scheduledAt = requiredText(args, "scheduledAt", 40);
        String priority = optionalText(args, "priority", 16);
        return new AgentActionDraftChoice.Propose(code, task, scheduledAt, priority, duration(args));
    }

    private AgentActionDraftChoice.ProposeTyped workTask(JsonNode args) {
        keys(args, WORK_TASK_KEYS);
        requiredText(args, "title", 150);
        requiredText(args, "scheduledAt", 40);
        requiredText(args, "dueAt", 40);
        optionalText(args, "busyUntil", 40);
        optionalText(args, "description", 2000);
        optionalText(args, "priority", 16);
        optionalText(args, "assignedMembershipId", 36);
        return new AgentActionDraftChoice.ProposeTyped("work_task.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped feedingSchedule(JsonNode args) {
        keys(args, FEEDING_KEYS);
        if (args.has("barnId") == args.has("productionBatchId")) throw invalid();
        if (args.has("barnId")) requiredText(args, "barnId", 36);
        if (args.has("productionBatchId")) requiredText(args, "productionBatchId", 36);
        requiredText(args, "feedTypeId", 36);
        requiredText(args, "scheduledTime", 8);
        requiredText(args, "startDate", 10);
        requiredText(args, "endDate", 10);
        requiredText(args, "frequency", 8);
        optionalText(args, "assignedMembershipId", 36);
        if (!args.path("plannedQuantity").isNumber()) throw invalid();
        duration(args);
        return new AgentActionDraftChoice.ProposeTyped("feeding_schedule.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped vaccinationSchedule(JsonNode args) {
        keys(args, VACCINATION_KEYS);
        if (!"CATTLE".equals(requiredText(args, "targetScope", 6))) throw invalid();
        JsonNode cattle = args.path("cattleIds");
        if (!cattle.isArray() || cattle.isEmpty() || cattle.size() > 20) throw invalid();
        for (JsonNode id : cattle) {
            if (!id.isTextual() || id.textValue().isBlank() || id.textValue().length() > 36) throw invalid();
        }
        requiredText(args, "vaccineName", 150);
        requiredText(args, "preventedDisease", 200);
        requiredText(args, "plannedDosage", 500);
        requiredText(args, "scheduledDate", 10);
        optionalText(args, "scheduledTime", 8);
        duration(args);
        optionalText(args, "assignedMembershipId", 36);
        return new AgentActionDraftChoice.ProposeTyped("vaccination_schedule.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped salePlan(JsonNode args) {
        keys(args, SALE_PLAN_KEYS);
        requiredText(args, "name", 150);
        requiredText(args, "expectedSaleDate", 10);
        optionalText(args, "selectionCriteria", 2000);
        optionalText(args, "note", 2000);
        JsonNode items = args.path("items");
        if (!items.isArray() || items.size() > 20) throw invalid();
        for (JsonNode item : items) {
            if (!item.isObject()) throw invalid();
            keys(item, SALE_ITEM_KEYS);
            requiredText(item, "cattleId", 36);
            requiredText(item, "preparationStatus", 16);
            optionalText(item, "note", 2000);
            for (String field : Set.of("expectedWeightKg", "expectedPricePerKg")) {
                if (item.has(field) && !item.path(field).isNumber()) throw invalid();
            }
        }
        return new AgentActionDraftChoice.ProposeTyped("sale_plan.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped careRecord(JsonNode args) {
        keys(args, CARE_RECORD_KEYS);
        if (args.has("barnId") == args.has("cattleId")) throw invalid();
        if (args.has("barnId")) requiredText(args, "barnId", 36);
        if (args.has("cattleId")) requiredText(args, "cattleId", 36);
        optionalText(args, "scheduleId", 36);
        requiredText(args, "performedAt", 40);
        requiredText(args, "content", 2000);
        requiredText(args, "result", 2000);
        optionalText(args, "note", 2000);
        return new AgentActionDraftChoice.ProposeTyped("care_record.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped feedingLog(JsonNode args) {
        keys(args, FEEDING_LOG_KEYS);
        if (args.has("barnId") == args.has("productionBatchId")
                || args.has("scheduleId") != args.has("occurrenceAt")) throw invalid();
        if (args.has("barnId")) requiredText(args, "barnId", 36);
        if (args.has("productionBatchId")) requiredText(args, "productionBatchId", 36);
        requiredText(args, "feedTypeId", 36);
        if (args.has("scheduleId")) requiredText(args, "scheduleId", 36);
        if (args.has("occurrenceAt")) requiredText(args, "occurrenceAt", 40);
        requiredText(args, "fedAt", 40);
        optionalText(args, "note", 2000);
        if (!args.path("actualQuantity").isNumber()) throw invalid();
        return new AgentActionDraftChoice.ProposeTyped("feeding_log.create", args.deepCopy());
    }

    private AgentActionDraftChoice.ProposeTyped vaccinationRecord(JsonNode args) {
        keys(args, VACCINATION_RECORD_KEYS);
        if (args.has("scheduleId") != args.has("targetId")) throw invalid();
        requiredText(args, "cattleId", 36);
        if (args.has("scheduleId")) requiredText(args, "scheduleId", 36);
        if (args.has("targetId")) requiredText(args, "targetId", 36);
        requiredText(args, "vaccineName", 150);
        requiredText(args, "dosage", 500);
        requiredText(args, "vaccinatedAt", 40);
        optionalText(args, "vaccineLot", 200);
        optionalText(args, "reaction", 2000);
        optionalText(args, "note", 2000);
        return new AgentActionDraftChoice.ProposeTyped("vaccination_record.create", args.deepCopy());
    }

    private AgentActionDraftChoice.NoAction noAction(JsonNode args) {
        keys(args, NO_ACTION_KEYS);
        AgentActionDraftChoice.Reason reason = AgentActionDraftChoice.Reason.valueOf(
                requiredText(args, "reason", 32));
        String missing = optionalText(args, "missingField", 32);
        if (reason == AgentActionDraftChoice.Reason.MISSING_DETAILS && missing == null) throw invalid();
        if (reason == AgentActionDraftChoice.Reason.UNSUPPORTED && missing != null) throw invalid();
        return new AgentActionDraftChoice.NoAction(reason,
                missing == null ? null : AgentActionDraftChoice.MissingField.valueOf(missing));
    }

    private Integer duration(JsonNode args) {
        JsonNode value=args.get("durationMinutes");
        if (value==null || value.isNull()) return null; // Missing evidence becomes clarification at the domain boundary.
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<1 || value.intValue()>1440) throw invalid();
        return value.intValue();
    }

    private void keys(JsonNode args, Set<String> allowed) {
        args.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw invalid();
        });
    }

    private String requiredText(JsonNode node, String field, int limit) {
        String value = optionalText(node, field, limit);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }

    private String optionalText(JsonNode node, String field, int limit) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().length() > limit) throw invalid();
        return value.textValue();
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent could not interpret this request safely");
    }
}
