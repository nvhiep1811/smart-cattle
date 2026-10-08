package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionAssessmentContractTest {
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String DATA = """
        {"predicted_label":"HEALTHY","confidence":79.99,"model_version":"v1",
         "disease_name":"HEALTHY","description":"Preliminary label","is_healthy":true,
         "processing_time_ms":12.5,"disclaimer":"Not clinical"}
        """;
    private static final String ASSESSMENT = """
        {"status":"NEEDS_REVIEW","reason_codes":["LOW_CONFIDENCE"],"policy_version":"fixture-v1",
         "confidence_warning_threshold":80,"quality_metrics":{
         "short_edge_px":224,"sharpness_variance":5.5,"mean_luminance":128}}
        """;

    @Test void legacyUpstreamRequiresReviewButLegacyHistoryIsNotAssessed() {
        var upstream = mapper.valueToTree(decode(null));
        assertThat(upstream.at("/assessment/status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(upstream.at("/assessment/reasonCodes/0").asText()).isEqualTo("POLICY_UNAVAILABLE");
        var legacy = mapper.valueToTree(new VisionResult(VisionResult.Label.HEALTHY, 79.99,
            "v1", "HEALTHY", "Preliminary label", true, 12.5, "Not clinical"));
        assertThat(legacy.at("/assessment/status").asText()).isEqualTo("NOT_ASSESSED");
        assertThat(legacy.at("/assessment/reasonCodes/0").asText()).isEqualTo("LEGACY_NOT_ASSESSED");
    }

    @Test void newAssessmentPreservesLabelAndScore() {
        var result = decode(ASSESSMENT);
        assertThat(result.predictedLabel()).isEqualTo(VisionResult.Label.HEALTHY);
        assertThat(result.confidence()).isEqualTo(79.99);
        assertThat(mapper.valueToTree(result).at("/assessment/confidenceWarningThreshold").asDouble()).isEqualTo(80);
        assertThat(mapper.valueToTree(decode(ASSESSMENT.replace("NEEDS_REVIEW", "NO_WARNING")
            .replace("[\"LOW_CONFIDENCE\"]", "[]"), DATA.replace("79.99", "80")))
            .at("/assessment/status").asText()).isEqualTo("NO_WARNING");
    }

    @Test void invalidAssessmentNeverDowngradesToLegacy() {
        for (String bad : List.of("null", "{}", ASSESSMENT.replace("80", "true"),
            ASSESSMENT.replace("80", "101"), ASSESSMENT.replace("80", "1e9999"),
            ASSESSMENT.replace("80", "NaN"), ASSESSMENT.replace("LOW_CONFIDENCE", "UNKNOWN"),
            ASSESSMENT.replace("NEEDS_REVIEW", "NOT_ASSESSED"),
            ASSESSMENT.replace("NEEDS_REVIEW", "NO_WARNING"),
            ASSESSMENT.replace("[\"LOW_CONFIDENCE\"]", "[]"),
            ASSESSMENT.replace("[\"LOW_CONFIDENCE\"]", "[\"LOW_CONFIDENCE\",\"LOW_CONFIDENCE\"]"),
            ASSESSMENT.replace("224", "true"), ASSESSMENT.replace("224", "224.5"),
            ASSESSMENT.replace("5.5", "-1"), ASSESSMENT.replace("128", "256"),
            ASSESSMENT.replace("\"status\":", "\"extra\":1,\"status\":"),
            ASSESSMENT.replace("\"status\":", "\"status\":\"NO_WARNING\",\"status\":"),
            ASSESSMENT.replace("80", "79.99"))) {
            assertThatThrownBy(() -> decode(bad)).as(bad).isInstanceOf(VisionClientException.class);
        }
    }

    private VisionResult decode(String assessment) { return decode(assessment, DATA); }
    private VisionResult decode(String assessment, String data) {
        String payload = assessment == null ? data : data.strip().substring(0, data.strip().length() - 1)
            + ",\"assessment\":" + assessment + "}";
        return decoder.decode(("{\"code\":\"SUCCESS\",\"message\":\"OK\",\"data\":" + payload + "}")
            .getBytes(StandardCharsets.UTF_8));
    }
}
