package com.smartcattle.core_service.domain.agent;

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
    private static final Set<String> PROPOSE_KEYS = Set.of("cattleCode", "taskContent", "scheduledAt", "priority");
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
            return switch (name) {
                case "propose_care_schedule" -> proposal(args);
                case "no_action" -> noAction(args);
                default -> throw invalid();
            };
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private AgentActionDraftChoice.Propose proposal(JsonNode args) {
        keys(args, PROPOSE_KEYS);
        String code = requiredText(args, "cattleCode", 100);
        String task = requiredText(args, "taskContent", 2000);
        String scheduledAt = requiredText(args, "scheduledAt", 40);
        String priority = optionalText(args, "priority", 16);
        return new AgentActionDraftChoice.Propose(code, task, scheduledAt, priority);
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
        if (value == null) return null;
        if (!value.isTextual() || value.textValue().length() > limit) throw invalid();
        return value.textValue();
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent could not interpret this request safely");
    }
}
