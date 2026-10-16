package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.AgentIntent;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Mode;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Component
public final class BusinessToolInputPolicy {
    private final JsonMapper json;
    public BusinessToolInputPolicy(JsonMapper json) { this.json = json; }
    public AgentIntent read(Definition definition, JsonNode arguments) {
        if (definition == null || definition.mode() != Mode.READ || arguments == null || !arguments.isObject()
                || json.writeValueAsBytes(arguments).length > 4096) throw invalid();
        JsonNode properties = json.readTree(definition.inputSchema()).path("properties");
        if (!arguments.propertyNames().equals(properties.propertyNames())) throw invalid();
        try {
            String resource = value(arguments, "resourceId"), search = value(arguments, "search");
            String from = value(arguments, "from"), to = value(arguments, "to");
            if (resource != null && !UUID.fromString(resource).toString().equalsIgnoreCase(resource)) throw invalid();
            if (search != null && (search.isBlank() || search.length() > 80)) throw invalid();
            if (from != null) {
                if (!from.matches("\\d{4}-\\d{2}-\\d{2}") || !to.matches("\\d{4}-\\d{2}-\\d{2}")) throw invalid();
                long days = ChronoUnit.DAYS.between(LocalDate.parse(from), LocalDate.parse(to));
                if (days < 1 || days > 366) throw invalid();
            }
            return new AgentIntent(ReplyKind.READ, definition.name(), resource, search, from, to, null, null);
        } catch (IllegalArgumentException | DateTimeException exception) { throw invalid(); }
    }
    private String value(JsonNode arguments, String key) {
        JsonNode value = arguments.get(key);
        if (value == null) return null;
        if (!value.isString() || value.asText().isBlank() || value.asText().length() > 200) throw invalid();
        return value.asText();
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT, "Invalid business tool arguments"); }
}
