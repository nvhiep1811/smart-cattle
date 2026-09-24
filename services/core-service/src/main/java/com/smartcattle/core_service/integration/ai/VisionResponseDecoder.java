package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import static com.smartcattle.core_service.integration.ai.VisionClientException.Reason.INVALID_RESPONSE;

/** Strict upstream boundary. Does not change Core's shared ObjectMapper. */
public final class VisionResponseDecoder {
    private static final Set<String> ENVELOPE = Set.of("code", "message", "data");
    private static final Set<String> DATA = Set.of("predicted_label", "confidence", "model_version",
        "disease_name", "description", "is_healthy", "processing_time_ms", "disclaimer");
    private final ObjectMapper mapper = new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public VisionResult decode(byte[] body) {
        if (body == null || body.length == 0 || body.length > 1048576) throw invalid();
        try {
            JsonNode root = mapper.readTree(body);
            fields(root, ENVELOPE);
            if (!"SUCCESS".equals(text(root, "code"))) throw invalid();
            text(root, "message");
            JsonNode data = root.get("data");
            fields(data, DATA);
            VisionResult.Label label = VisionResult.Label.valueOf(text(data, "predicted_label"));
            double confidence = number(data, "confidence");
            if (confidence < 0 || confidence > 100) throw invalid();
            String version = text(data, "model_version");
            if (version.length() > 100 || !version.equals(version.strip())) throw invalid();
            JsonNode healthy = data.get("is_healthy");
            if (!healthy.isBoolean() || healthy.booleanValue() != (label == VisionResult.Label.HEALTHY)) throw invalid();
            double time = number(data, "processing_time_ms");
            if (time < 0) throw invalid();
            return new VisionResult(label, confidence, version, text(data, "disease_name"),
                text(data, "description"), healthy.booleanValue(), time, text(data, "disclaimer"));
        } catch (IOException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static void fields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject()) throw invalid();
        Set<String> actual = new HashSet<>();
        node.fieldNames().forEachRemaining(actual::add);
        if (!actual.equals(expected)) throw invalid();
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private static double number(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isNumber() || !Double.isFinite(value.doubleValue())) throw invalid();
        return value.doubleValue();
    }

    private static VisionClientException invalid() { return new VisionClientException(INVALID_RESPONSE); }
}
