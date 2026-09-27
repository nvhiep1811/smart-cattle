package com.smartcattle.core_service.domain.agent;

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
public class GeminiIntentDecoder {
    private static final Set<String> KEYS = Set.of("toolName", "cattleId", "search");
    private static final Set<String> READ_TOOLS = Set.of("cattle.get", "cattle.list", "cattle.growth", "none");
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
            if (text.length() > 4096) throw invalid();
            JsonNode intent = json.readTree(text);
            if (intent == null || !intent.isObject()) throw invalid();
            var fields = intent.fieldNames();
            while (fields.hasNext()) if (!KEYS.contains(fields.next())) throw invalid();
            String name = text(intent, "toolName");
            String cattleId = text(intent, "cattleId");
            String search = text(intent, "search");
            if (name == null || !READ_TOOLS.contains(name)) throw invalid();
            if ("none".equals(name) && (cattleId != null || search != null)) throw invalid();
            return new AgentIntent(name, cattleId, search);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw invalid();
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
