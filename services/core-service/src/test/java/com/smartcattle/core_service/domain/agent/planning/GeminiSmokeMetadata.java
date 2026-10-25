package com.smartcattle.core_service.domain.agent.planning;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Test-only diagnostics. Never copies provider text, field names, IDs or arguments. */
final class GeminiSmokeMetadata {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FINISH_REASONS = Set.of(
            "STOP", "MAX_TOKENS", "SAFETY", "RECITATION", "MALFORMED_FUNCTION_CALL",
            "UNEXPECTED_TOOL_CALL", "OTHER");

    private GeminiSmokeMetadata() { }

    static String describe(String body) {
        if (body == null || body.getBytes(StandardCharsets.UTF_8).length > 32768) {
            return "responseJson=unavailable";
        }
        try {
            JsonNode root = JSON.readTree(body);
            if (root == null || !root.isObject()) return "responseJson=invalid";
            JsonNode candidates = root.path("candidates");
            JsonNode first = candidates.path(0);
            String finish = first.path("finishReason").asText();
            JsonNode parts = first.path("content").path("parts");
            StringBuilder result = new StringBuilder("candidates=")
                    .append(candidates.isArray() ? candidates.size() : -1)
                    .append(" finish=").append(FINISH_REASONS.contains(finish) ? finish : "OTHER")
                    .append(" parts=").append(parts.isArray() ? parts.size() : -1);
            if (parts.isArray()) {
                for (JsonNode part : parts) {
                    result.append(" [text=").append(part.has("text"))
                            .append(" thought=").append(part.path("thought").asBoolean(false))
                            .append(" call=").append(part.has("functionCall")).append(']');
                }
            }
            JsonNode usage = root.path("usageMetadata");
            return result.append(" thoughtTokens=").append(count(usage.path("thoughtsTokenCount")))
                    .append(" outputTokens=").append(count(usage.path("candidatesTokenCount"))).toString();
        } catch (JsonProcessingException exception) {
            return "responseJson=invalid";
        }
    }

    private static int count(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0
                ? value.intValue() : -1;
    }
}
