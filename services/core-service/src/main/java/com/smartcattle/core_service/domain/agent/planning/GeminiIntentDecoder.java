package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
public class GeminiIntentDecoder {
    private static final Set<String> LEGACY_KEYS = Set.of("toolName", "cattleId", "search");
    private static final Set<String> NEW_KEYS = Set.of("kind", "toolName", "arguments");
    private static final Set<String> ARG_KEYS = Set.of("resourceId", "cattleCode", "search", "from", "to", "unreadOnly", "missingField");
    private static final Set<String> LEGACY_READ_TOOLS = Set.of("cattle.get", "cattle.list", "cattle.growth");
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
        // A roster is a local owner-only request, never a model-selected grounding source.
        if ("work.assignee.list".equals(name)) throw invalid();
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
        String cattleCode = text(args, "cattleCode");
        String search = text(args, "search");
        String from = text(args, "from");
        String to = text(args, "to");
        String missingField = text(args, "missingField");
        JsonNode unread = args.get("unreadOnly");
        if (unread != null && !unread.isNull() && !unread.isBoolean()) throw invalid();
        Boolean unreadOnly = (unread == null || unread.isNull()) ? null : unread.booleanValue();

        AgentIntent decoded = new AgentIntent(kind, name, resourceId, search, from, to, unreadOnly, missingField, cattleCode);
        if (kind == ReplyKind.READ || (kind == ReplyKind.ADVICE && !"none".equals(name))) {
            validateRead(decoded);
            if (("barn.list".equals(name) || "production_batch.list".equals(name))
                    && (resourceId != null || cattleCode != null || search != null
                    || from != null || to != null || unreadOnly != null || missingField != null)) {
                throw invalid();
            }
        } else if (kind == ReplyKind.CLARIFICATION) {
            if (!MISSING_FIELDS.contains(missingField)) throw invalid();
            if ("none".equals(name)) {
                if (resourceId != null || cattleCode != null || search != null || from != null || to != null || unreadOnly != null) throw invalid();
            } else if (ReadToolAccessPolicy.isAgentReadTool(name)) {
                ToolQueryPolicy.validatePartialClarification(new ReadArguments(
                        name, resourceId, search, from, to, unreadOnly, missingField, cattleCode));
            } else {
                throw invalid();
            }
        } else {
            if (!"none".equals(name) || resourceId != null || cattleCode != null || search != null
                    || from != null || to != null || unreadOnly != null || missingField != null) {
                throw invalid();
            }
        }
        return decoded;
    }

    /** Common authority-free validation for typed READ and scoped ADVICE. */
    static void validateRead(AgentIntent intent) {
        ToolQueryPolicy.validateRead(new ReadArguments(intent.toolName(), intent.resourceId(), intent.search(),
                intent.from(), intent.to(), intent.unreadOnly(), intent.missingField(), intent.cattleCode()));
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
