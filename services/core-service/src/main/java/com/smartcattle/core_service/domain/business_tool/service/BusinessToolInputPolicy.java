package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.ToolQuery;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Mode;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Component
public final class BusinessToolInputPolicy {
    private final JsonMapper json;
    public BusinessToolInputPolicy(JsonMapper json) { this.json = json; }
    public ToolQuery read(Definition definition, JsonNode arguments) {
        if (definition == null || definition.mode() != Mode.READ || arguments == null || !arguments.isObject()
                || json.writeValueAsBytes(arguments).length > 4096) throw invalid();
        JsonNode schema = json.readTree(definition.inputSchema());
        JsonNode properties = schema.path("properties");
        if (!properties.propertyNames().containsAll(arguments.propertyNames())) throw invalid();
        for (JsonNode required : schema.path("required")) if (!arguments.has(required.asString())) throw invalid();
        try {
            String resource = value(arguments, "resourceId"), cattleCode = value(arguments, "cattleCode"),
                    search = value(arguments, "search");
            String from = value(arguments, "from"), to = value(arguments, "to");
            if ((from == null) != (to == null)) throw invalid();
            if (resource != null && !UUID.fromString(resource).toString().equalsIgnoreCase(resource)) throw invalid();
            if (cattleCode != null && cattleCode.trim().length() > 64) throw invalid();
            if (search != null && (search.isBlank() || search.length() > 80)) throw invalid();
            if (from != null) {
                if ("work.availability".equals(definition.name()) || "fcr.summary".equals(definition.name())
                        || "fattening.summary".equals(definition.name())) {
                    LocalDateTime start = timestamp(from), end = timestamp(to);
                    Duration length = Duration.between(start, end);
                    boolean availability = "work.availability".equals(definition.name());
                    if (length.isNegative() || length.isZero() || length.compareTo(Duration.ofDays(availability ? 1 : 366)) > 0) throw invalid();
                } else {
                    if (!from.matches("\\d{4}-\\d{2}-\\d{2}") || !to.matches("\\d{4}-\\d{2}-\\d{2}")) throw invalid();
                    long days = ChronoUnit.DAYS.between(LocalDate.parse(from), LocalDate.parse(to));
                    if (days < 1 || days > 366) throw invalid();
                }
            }
            return ToolQueryPolicy.parse(new ReadArguments(definition.name(), resource, search, from, to, null, null, cattleCode));
        } catch (IllegalArgumentException | DateTimeException exception) { throw invalid(); }
    }
    private LocalDateTime timestamp(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}")) throw invalid();
        LocalDateTime parsed = LocalDateTime.parse(value);
        if (parsed.getYear() < 1) throw invalid();
        return parsed;
    }
    private String value(JsonNode arguments, String key) {
        JsonNode value = arguments.get(key);
        if (value == null) return null;
        if (!value.isString() || value.asString().isBlank() || value.asString().length() > 200) throw invalid();
        return value.asString();
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT, "Invalid business tool arguments"); }
}
