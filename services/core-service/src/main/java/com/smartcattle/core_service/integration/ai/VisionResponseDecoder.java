package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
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
            Set<String> expected = new HashSet<>(DATA);
            if (data != null && data.has("assessment")) expected.add("assessment");
            if (data != null && data.has("inputAssessment")) expected.add("inputAssessment");
            if (data != null && data.has("screeningGuidance")) expected.add("screeningGuidance");
            fields(data, expected);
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
                text(data, "description"), healthy.booleanValue(), time, text(data, "disclaimer"),
                data.has("assessment") ? assessment(data.get("assessment")) : VisionAssessment.unavailable(null),
                data.has("inputAssessment") ? inputAssessment(data.get("inputAssessment")) : VisionInputAssessment.notChecked(),
                data.has("screeningGuidance") ? screeningGuidance(data.get("screeningGuidance")) : VisionScreeningGuidance.legacy());
        } catch (IOException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    public String decodeErrorCode(byte[] body) {
        if (body == null || body.length == 0 || body.length > 1048576) throw invalid();
        try {
            JsonNode root = mapper.readTree(body);
            fields(root, ENVELOPE);
            String code = text(root, "code");
            text(root, "message");
            if (code.length() > 100 || !root.get("data").isNull()) throw invalid();
            return code;
        } catch (IOException | IllegalArgumentException invalid) { throw invalid(); }
    }

    private static VisionInputAssessment inputAssessment(JsonNode node) {
        fields(node, Set.of("status", "gateModelVersion", "gatePolicyVersion"));
        return new VisionInputAssessment(VisionInputAssessment.Status.valueOf(text(node, "status")),
            node.get("gateModelVersion").isNull() ? null : text(node, "gateModelVersion"),
            node.get("gatePolicyVersion").isNull() ? null : text(node, "gatePolicyVersion"));
    }

    private static VisionScreeningGuidance screeningGuidance(JsonNode node) {
        fields(node, Set.of("policyVersion", "reasonCodes", "recommendedActions"));
        String version = text(node, "policyVersion"); // Explicit upstream legacy/null is not fresh evidence.
        JsonNode reasons = node.get("reasonCodes"), actions = node.get("recommendedActions");
        if (!reasons.isArray() || reasons.size() > VisionScreeningGuidance.Reason.values().length
            || !actions.isArray() || actions.size() > VisionScreeningGuidance.Action.values().length) throw invalid();
        List<VisionScreeningGuidance.Reason> parsedReasons = new ArrayList<>();
        for (JsonNode reason : reasons) {
            if (!reason.isTextual()) throw invalid();
            parsedReasons.add(VisionScreeningGuidance.Reason.valueOf(reason.textValue()));
        }
        List<VisionScreeningGuidance.Action> parsedActions = new ArrayList<>();
        for (JsonNode action : actions) {
            if (!action.isTextual()) throw invalid();
            parsedActions.add(VisionScreeningGuidance.Action.valueOf(action.textValue()));
        }
        return new VisionScreeningGuidance(version, parsedReasons, parsedActions);
    }

    private static VisionAssessment assessment(JsonNode node) {
        fields(node, Set.of("status", "reason_codes", "policy_version", "confidence_warning_threshold", "quality_metrics"));
        VisionAssessment.Status status = VisionAssessment.Status.valueOf(text(node, "status"));
        if (status == VisionAssessment.Status.NOT_ASSESSED) throw invalid();
        JsonNode reasons = node.get("reason_codes");
        if (!reasons.isArray() || reasons.size() > VisionAssessment.Reason.values().length) throw invalid();
        List<VisionAssessment.Reason> parsed = new ArrayList<>();
        for (JsonNode reason : reasons) {
            if (!reason.isTextual()) throw invalid();
            parsed.add(VisionAssessment.Reason.valueOf(reason.textValue()));
        }
        String version = node.get("policy_version").isNull() ? null : text(node, "policy_version");
        Double threshold = node.get("confidence_warning_threshold").isNull() ? null : number(node, "confidence_warning_threshold");
        JsonNode metrics = node.get("quality_metrics");
        VisionAssessment.QualityMetrics quality = null;
        if (!metrics.isNull()) {
            fields(metrics, Set.of("short_edge_px", "sharpness_variance", "mean_luminance"));
            JsonNode edge = metrics.get("short_edge_px");
            if (!edge.isIntegralNumber() || !edge.canConvertToInt()) throw invalid();
            quality = new VisionAssessment.QualityMetrics(edge.intValue(), number(metrics, "sharpness_variance"),
                number(metrics, "mean_luminance"));
        }
        return new VisionAssessment(status, parsed, version, threshold, quality);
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
