package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class AgentActionProposalInput {
    private static final Set<String> ALLOWED = Set.of("barnId", "cattleId", "taskContent",
            "scheduledAt", "priority", "assignedMembershipId");

    public CreateRequest parse(JsonNode body) {
        if (body == null || !body.isObject() || body.propertyNames().stream().anyMatch(name -> !ALLOWED.contains(name))) {
            throw invalid();
        }
        return new CreateRequest(uuid(body, "barnId"), uuid(body, "cattleId"), string(body, "taskContent"),
                scheduledAt(body), priority(body), uuid(body, "assignedMembershipId"));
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
        if (!value.isTextual()) throw invalid();
        return value.asText();
    }

    private AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid action proposal request");
    }
}
