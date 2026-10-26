package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionScreeningGuidanceContractTest {
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String DATA = """
        {"predicted_label":"HEALTHY","confidence":79.99,"model_version":"v1",
        "disease_name":"HEALTHY","description":"Preliminary label","is_healthy":true,
        "processing_time_ms":12.5,"disclaimer":"Not clinical"}
        """;
    private static final String GUIDANCE = """
        {"policyVersion":"screening-guidance-v1",
         "reasonCodes":["INPUT_SCOPE_NOT_VERIFIED","RESULT_REQUIRES_REVIEW","OTHER_DISEASES_NOT_EXCLUDED"],
         "recommendedActions":["PROVIDE_CONTEXT_PHOTO","CONSULT_VETERINARIAN"]}
        """;

    @Test void oldPayloadRemainsLegacyWithoutInventingNewAdvice() {
        var result = mapper.valueToTree(decode(null));
        assertThat(result.at("/screeningGuidance/reasonCodes/0").asText()).isEqualTo("LEGACY_NOT_ASSESSED");
        assertThat(result.at("/screeningGuidance/policyVersion").isNull()).isTrue();
        assertThat(result.at("/screeningGuidance/recommendedActions").size()).isZero();
    }

    @Test void newPayloadPreservesScoreAndAdviceAndRoundTripsSnapshot() throws Exception {
        var result = decode(GUIDANCE);
        assertThat(result.confidence()).isEqualTo(79.99);
        assertThat(mapper.valueToTree(result).at("/screeningGuidance/recommendedActions/1").asText())
            .isEqualTo("CONSULT_VETERINARIAN");
        assertThat(mapper.readValue(mapper.writeValueAsBytes(result), VisionResult.class)).isEqualTo(result);
    }

    @Test void malformedOrContradictoryGuidanceNeverDowngradesToLegacy() {
        for (String bad : List.of("null", "{}", GUIDANCE.replace("screening-guidance-v1", "future-v2"),
            GUIDANCE.replace("OTHER_DISEASES_NOT_EXCLUDED", "SUSPECTED_LSD"),
            GUIDANCE.replace("PROVIDE_CONTEXT_PHOTO", "OTHER"),
            GUIDANCE.replace("\"INPUT_SCOPE_NOT_VERIFIED\",", ""),
            GUIDANCE.replace("\"RESULT_REQUIRES_REVIEW\",", ""),
            GUIDANCE.replace("\"PROVIDE_CONTEXT_PHOTO\",\"CONSULT_VETERINARIAN\"", "\"CONSULT_VETERINARIAN\",\"PROVIDE_CONTEXT_PHOTO\""),
            GUIDANCE.replace("\"PROVIDE_CONTEXT_PHOTO\",", "\"PROVIDE_CONTEXT_PHOTO\",\"PROVIDE_CONTEXT_PHOTO\","),
            GUIDANCE.replace("\"policyVersion\":", "\"extra\":true,\"policyVersion\":"),
            GUIDANCE.replace("\"policyVersion\":", "\"policyVersion\":\"duplicate\",\"policyVersion\":"),
            "{\"policyVersion\":null,\"reasonCodes\":[\"LEGACY_NOT_ASSESSED\"],\"recommendedActions\":[]}")) {
            assertThatThrownBy(() -> decode(bad)).as(bad).isInstanceOf(VisionClientException.class);
        }
    }

    @Test void trailingJsonIsRejected() {
        assertThatThrownBy(() -> decoder.decode((payload(GUIDANCE)+" {}").getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(VisionClientException.class);
    }

    private VisionResult decode(String guidance) { return decoder.decode(payload(guidance).getBytes(StandardCharsets.UTF_8)); }
    private String payload(String guidance) {
        String data = guidance == null ? DATA : DATA.strip().substring(0, DATA.strip().length()-1)
            + ",\"screeningGuidance\":" + guidance + "}";
        return "{\"code\":\"SUCCESS\",\"message\":\"OK\",\"data\":"+data+"}";
    }
}
