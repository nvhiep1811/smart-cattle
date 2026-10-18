package com.smartcattle.core_service.domain.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

@Component
public class GeminiIntentDecoder {
    private static final Set<String> LEGACY_KEYS = Set.of("toolName", "cattleId", "search");
    private static final Set<String> NEW_KEYS = Set.of("kind", "toolName", "arguments");
    private static final Set<String> ARG_KEYS = Set.of("resourceId", "search", "from", "to", "unreadOnly", "missingField");
    private static final Set<String> LEGACY_READ_TOOLS = Set.of("cattle.get", "cattle.list", "cattle.growth");
    private static final Set<String> OPERATION_LIST_TOOLS = Set.of(
            "feeding.schedule.list", "care.schedule.list", "vaccination.schedule.list",
            "feeding.log.list", "care.record.list", "vaccination.record.list", "work.list",
            "expense.list", "sale.plan.list", "health.record.list", "sale.transaction.list",
            "barn.list", "production_batch.list");
    private static final Set<String> OPERATION_GET_TOOLS = Set.of(
            "feeding.schedule.get", "care.schedule.get", "vaccination.schedule.get",
            "feeding.log.get", "care.record.get", "vaccination.record.get", "work.get",
            "expense.get", "sale.plan.get", "health.record.get", "diagnosis.history",
            "sale.transaction.get", "barn.get", "production_batch.get", "cattle.history");
    private static final Set<String> MISSING_FIELDS = Set.of("OBJECT", "DATE", "TIME", "SCOPE", "QUANTITY", "RESULT");
    private final ObjectMapper json;

    public GeminiIntentDecoder(ObjectMapper json) {
        this.json = json.copy();
        this.json.getFactory().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
        this.json.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public AgentIntent decode(String responseBody) {
        if (responseBody == null || responseBody.getBytes(StandardCharsets.UTF_8).length > 65536) throw invalid();
        try {
            JsonNode response = json.readTree(responseBody);
            if (response == null || !response.isObject()) throw invalid();
            JsonNode candidates = response.path("candidates");
            if (!candidates.isArray() || candidates.size() != 1) throw invalid();
            if (!"STOP".equals(candidates.get(0).path("finishReason").textValue())) throw invalid();
            JsonNode parts = candidates.get(0).path("content").path("parts");
            if (!parts.isArray() || parts.size() != 1 || !parts.get(0).path("text").isTextual()) throw invalid();
            String text = parts.get(0).path("text").textValue();
            return decodeContent(text);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    public AgentIntent decodeContent(String text) {
        if (text == null || text.length() > 4096) throw invalid();
        try {
            JsonNode intent = json.readTree(text);
            if (intent == null || !intent.isObject()) throw invalid();
            return intent.has("kind") ? decodeTyped(intent) : decodeLegacy(intent);
        } catch (JsonProcessingException | IllegalArgumentException exception) { throw invalid(); }
    }

    private static AgentIntent decodeLegacy(JsonNode intent) {
            var fields = intent.fieldNames();
            while (fields.hasNext()) if (!LEGACY_KEYS.contains(fields.next())) throw invalid();
            String name = text(intent, "toolName");
            String cattleId = text(intent, "cattleId");
            String search = text(intent, "search");
            if (name == null || (!LEGACY_READ_TOOLS.contains(name) && !"none".equals(name))) throw invalid();
            if ("none".equals(name) && (cattleId != null || search != null)) throw invalid();
            return new AgentIntent(name, cattleId, search);
    }

    private static AgentIntent decodeTyped(JsonNode intent) {
        if (intent.size() != 3) throw invalid();
        var fields = intent.fieldNames();
        while (fields.hasNext()) if (!NEW_KEYS.contains(fields.next())) throw invalid();
        String rawKind = text(intent, "kind");
        String name = text(intent, "toolName");
        JsonNode args = intent.get("arguments");
        if (rawKind == null || name == null || args == null || !args.isObject()) throw invalid();
        ReplyKind kind;
        try {
            kind = ReplyKind.valueOf(rawKind);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (kind == ReplyKind.FAILURE) throw invalid();
        var argFields = args.fieldNames();
        while (argFields.hasNext()) if (!ARG_KEYS.contains(argFields.next())) throw invalid();
        String resourceId = text(args, "resourceId");
        String search = text(args, "search");
        String from = text(args, "from");
        String to = text(args, "to");
        String missingField = text(args, "missingField");
        JsonNode unread = args.get("unreadOnly");
        if (unread != null && !unread.isBoolean()) throw invalid();
        Boolean unreadOnly = unread == null ? null : unread.booleanValue();

        AgentIntent decoded = new AgentIntent(kind, name, resourceId, search, from, to, unreadOnly, missingField);
        if (kind == ReplyKind.READ || (kind == ReplyKind.ADVICE && !"none".equals(name))) {
            validateRead(decoded);
            if (("barn.list".equals(name) || "production_batch.list".equals(name)) && !args.isEmpty()) throw invalid();
        } else {
            if (!"none".equals(name) || resourceId != null || search != null
                    || from != null || to != null || unreadOnly != null) throw invalid();
            if (kind == ReplyKind.CLARIFICATION) {
                if (!MISSING_FIELDS.contains(missingField)) throw invalid();
            } else if (missingField != null || (kind == ReplyKind.ADVICE && !args.isEmpty())) {
                throw invalid();
            }
        }
        return decoded;
    }

    /** Common authority-free validation for typed READ and scoped ADVICE. */
    static void validateRead(AgentIntent intent) {
            String name = intent.toolName();
            String resourceId = intent.resourceId();
            String search = intent.search();
            String from = intent.from();
            String to = intent.to();
            Boolean unreadOnly = intent.unreadOnly();
            String missingField = intent.missingField();
            if (missingField != null) throw invalid();
            if ("finance.summary".equals(name) || "growth.report".equals(name)
                    || "health.report".equals(name) || "feeding.report".equals(name)) {
                if (resourceId != null && (!"growth.report".equals(name) || !canonicalUuid(resourceId)) || search != null || unreadOnly != null
                        || from == null || to == null
                        || !validDate(from, false) || !validDate(to, false)) throw invalid();
            } else if ("herd.report".equals(name)) {
                if (resourceId != null || search != null || from != null || to != null
                        || unreadOnly != null) throw invalid();
            } else if ("work.availability".equals(name)) {
                if (resourceId != null || search != null || unreadOnly != null
                        || !validDate(from, true) || !validDate(to, true)) throw invalid();
                Duration length = Duration.between(LocalDateTime.parse(from), LocalDateTime.parse(to));
                if (length.isZero() || length.isNegative() || length.compareTo(Duration.ofDays(1)) > 0
                        || LocalDateTime.parse(from).getYear() < 1) throw invalid();
            } else if ("fcr.summary".equals(name)) {
                if (resourceId == null || !canonicalUuid(resourceId) || search != null || unreadOnly != null
                        || from == null || to == null
                        || !validDate(from, true) || !validDate(to, true)) throw invalid();
            } else if (from != null || to != null) {
                throw invalid();
            } else if ("cattle.list".equals(name)) {
                if (resourceId != null || unreadOnly != null || search == null
                        || search.isBlank() || search.length() > 80) throw invalid();
            } else if (LEGACY_READ_TOOLS.contains(name) || OPERATION_GET_TOOLS.contains(name)) {
                if (search != null || unreadOnly != null || resourceId == null
                        || !canonicalUuid(resourceId)) throw invalid();
            } else if (OPERATION_LIST_TOOLS.contains(name)) {
                if (resourceId != null || search != null || unreadOnly != null) throw invalid();
            } else if ("notifications.list".equals(name)) {
                if (resourceId != null || search != null) throw invalid();
            } else {
                throw invalid();
            }
    }

    private static boolean validDate(String value, boolean withTime) {
        if (value == null || !value.matches(withTime
                ? "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}" : "\\d{4}-\\d{2}-\\d{2}")) return false;
        try {
            if (withTime) LocalDateTime.parse(value); else LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static boolean canonicalUuid(String value) {
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().length() > 200) throw invalid();
        return value.textValue();
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent could not interpret this request safely");
    }
}
