package com.smartcattle.core_service.domain.agent.planning;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiSmokeMetadataTest {
    @Test
    void exposesShapeAndTokenCountsButNeverResponseContent() {
        String summary = GeminiSmokeMetadata.describe("""
                {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[
                  {"text":"PRIVATE_RESPONSE","thought":true},
                  {"functionCall":{"id":"PRIVATE_ID","name":"propose_care_schedule",
                    "args":{"taskContent":"PRIVATE_TASK"}},"thoughtSignature":"PRIVATE_SIGNATURE"}
                ]}}],"usageMetadata":{"thoughtsTokenCount":487,"candidatesTokenCount":25}}
                """);
        assertThat(summary).contains("finish=MAX_TOKENS", "candidates=1", "parts=2",
                "text=true", "thought=true", "call=true", "thoughtTokens=487", "outputTokens=25")
                .doesNotContain("PRIVATE", "taskContent", "propose_care_schedule");
    }

    @Test
    void unknownMetadataCannotLeakProviderControlledStrings() {
        String summary = GeminiSmokeMetadata.describe("""
                {"candidates":[{"finishReason":"PRIVATE_FINISH","content":{"parts":[
                  {"PRIVATE_KEY":"PRIVATE_VALUE","functionCall":{"name":"PRIVATE_FUNCTION"}}
                ]}}],"usageMetadata":{"thoughtsTokenCount":"PRIVATE_TOKEN"}}
                """);
        assertThat(summary).contains("finish=OTHER", "call=true", "thoughtTokens=-1")
                .doesNotContain("PRIVATE");
    }

    @Test
    void malformedOrOversizedBodiesProduceOnlyFixedDiagnostic() {
        assertThat(GeminiSmokeMetadata.describe("PRIVATE_NOT_JSON")).isEqualTo("responseJson=invalid");
        assertThat(GeminiSmokeMetadata.describe("x".repeat(32769))).isEqualTo("responseJson=unavailable");
        assertThat(GeminiSmokeMetadata.describe(null)).isEqualTo("responseJson=unavailable");
    }
}
