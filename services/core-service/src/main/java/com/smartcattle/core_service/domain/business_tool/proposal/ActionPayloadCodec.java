package com.smartcattle.core_service.domain.business_tool.proposal;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component("agentActionProposalInput")
public class ActionPayloadCodec {
    private final JsonMapper json;
    private static final Set<String> ALLOWED = Set.of("barnId", "cattleId", "taskContent",
            "scheduledAt", "priority", "assignedMembershipId", "durationMinutes");

    public ActionPayloadCodec(JsonMapper json) {
        this.json = json;
    }

    public BusinessActionCommand parseStored(String toolName, JsonNode body) {
        if (toolName == null || body == null || !body.isObject()) throw invalid();
        try {
            return switch (toolName) {
                case "growth_record.create" -> {
                    canonicalUuid(body, "cattleId");
                    localTimestamp(body, "measuredAt");
                    if (!body.path("weightKg").isNumber()) throw invalid();
                    yield new BusinessActionCommand.GrowthRecord(decode(body, CattleActionPayloads.Growth.class,
                            "cattleId", "measuredAt", "weightKg", "note"));
                }
                case "cattle_movement.create" -> {
                    canonicalUuid(body, "cattleId"); canonicalUuid(body, "toBarnId");
                    localTimestamp(body, "movedAt");
                    yield new BusinessActionCommand.CattleMovement(decode(body, CattleActionPayloads.Movement.class,
                            "cattleId", "toBarnId", "movedAt", "reason"));
                }
                case "care_schedule.create" -> new BusinessActionCommand.CareSchedule(parse(body));
                case "feeding_schedule.create" -> new BusinessActionCommand.FeedingSchedule(
                        decode(body, FeedDtos.ScheduleRequest.class, "barnId", "productionBatchId",
                                "feedTypeId", "plannedQuantity", "scheduledTime", "startDate", "endDate",
                                "frequency", "assignedMembershipId", "durationMinutes"));
                case "vaccination_schedule.create" -> new BusinessActionCommand.VaccinationSchedule(
                        decode(body, VaccinationDtos.ScheduleRequest.class, "targetScope", "barnId",
                                "cattleIds", "vaccineName", "preventedDisease", "plannedDosage",
                                "scheduledDate", "assignedMembershipId", "status", "scheduledTime", "durationMinutes"));
                case "work_task.create" -> new BusinessActionCommand.WorkTask(
                        decode(body, WorkTaskDtos.CreateRequest.class, "title", "description",
                                "scheduledAt", "dueAt", "priority", "assignedMembershipId", "busyUntil"));
                case "sale_plan.create" -> new BusinessActionCommand.SalePlan(salePlan(body));
                case "feeding_log.create" -> new BusinessActionCommand.FeedingLog(
                        decode(body, FeedDtos.LogRequest.class, "barnId", "productionBatchId", "feedTypeId",
                                "scheduleId", "occurrenceAt", "actualQuantity", "fedAt", "note"));
                case "care_record.create" -> new BusinessActionCommand.CareRecord(
                        decode(body, CareDtos.RecordRequest.class, "barnId", "cattleId", "scheduleId",
                                "performedAt", "content", "result", "note"));
                case "vaccination_record.create" -> new BusinessActionCommand.VaccinationRecord(
                        decode(body, VaccinationDtos.RecordRequest.class, "cattleId", "scheduleId", "targetId",
                                "vaccineName", "dosage", "vaccinatedAt", "vaccineLot", "reaction", "note"));
                default -> throw invalid();
            };
        } catch (AppException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalid();
        }
    }

    private void canonicalUuid(JsonNode body, String field) {
        JsonNode value = body.path(field);
        if (!value.isString() || !UUID.fromString(value.asString()).toString().equalsIgnoreCase(value.asString())) throw invalid();
    }

    private void localTimestamp(JsonNode body, String field) {
        JsonNode value = body.path(field);
        if (!value.isString() || value.asString().length() > 40) throw invalid();
        // Jackson can coerce a Z timestamp/array to LocalDateTime. Do not silently discard its timezone/type.
        LocalDateTime.parse(value.asString());
    }

    private SalePlanDtos.CreateRequest salePlan(JsonNode body) {
        fields(body, Set.of("name", "expectedSaleDate", "selectionCriteria", "note", "items"));
        JsonNode items = body.get("items");
        if (items != null && !items.isNull()) {
            if (!items.isArray()) throw invalid();
            for (JsonNode item : items) {
                fields(item, Set.of("cattleId", "expectedWeightKg", "expectedPricePerKg",
                        "preparationStatus", "note"));
            }
        }
        return json.readValue(body.toString(), SalePlanDtos.CreateRequest.class);
    }

    private <T> T decode(JsonNode body, Class<T> type, String... allowed) {
        fields(body, Set.of(allowed));
        return json.readValue(body.toString(), type);
    }

    private void fields(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()
                || body.propertyNames().stream().anyMatch(name -> !allowed.contains(name))) throw invalid();
    }

    public CreateRequest parse(JsonNode body) {
        if (body == null || !body.isObject() || body.propertyNames().stream().anyMatch(name -> !ALLOWED.contains(name))) {
            throw invalid();
        }
        return new CreateRequest(uuid(body, "barnId"), uuid(body, "cattleId"), string(body, "taskContent"),
                scheduledAt(body), priority(body), uuid(body, "assignedMembershipId"), duration(body));
    }

    private Integer duration(JsonNode body) {
        JsonNode value = body.get("durationMinutes");
        if (value == null || value.isNull()) return null; // Legacy proposals remain readable, not executable.
        if (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < 1 || value.intValue() > 1440) throw invalid();
        return value.intValue();
    }

    private UUID uuid(JsonNode body, String name) {
        String value = string(body, name);
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private LocalDateTime scheduledAt(JsonNode body) {
        String value = string(body, "scheduledAt");
        if (value == null) return null;
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private Priority priority(JsonNode body) {
        String value = string(body, "priority");
        if (value == null) return null;
        try {
            return Priority.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private String string(JsonNode body, String name) {
        JsonNode value = body.get(name);
        if (value == null || value.isNull()) return null;
        if (!value.isString()) throw invalid();
        return value.asString();
    }

    private AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid action proposal request");
    }
}
