package com.smartcattle.core_service.domain.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiIntentDecoderTest {
    private final GeminiIntentDecoder decoder = new GeminiIntentDecoder(new ObjectMapper());

    @Test
    void acceptsOnlyOneKnownReadIntentFromProviderResponse() {
        String response = """
                {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"toolName\\":\\"cattle.get\\",\\"cattleId\\":\\"00000000-0000-0000-0000-000000000001\\"}"}]}}]}
                """;
        assertThat(decoder.decode(response)).isEqualTo(new AgentIntent(
                "cattle.get", "00000000-0000-0000-0000-000000000001", null));
    }

    @Test
    void rejectsIncompleteOrMissingFinishReasonEvenWithValidIntent() {
        String complete = wrapper("{\"toolName\":\"cattle.list\",\"search\":\"BO-01\"}");
        assertThat(decoder.decode(complete).toolName()).isEqualTo("cattle.list");
        for (String reason : new String[]{"MAX_TOKENS", "SAFETY", "RECITATION", "OTHER", "stop", ""}) {
            assertUnavailable(complete.replace("\"STOP\"", "\"" + reason + "\""));
        }
        assertUnavailable(complete.replace("\"finishReason\":\"STOP\",", ""));
        assertUnavailable(complete.replace("\"STOP\"", "null"));
        assertUnavailable(complete.replace("\"STOP\"", "123"));
    }

    @Test
    void rejectsMutationNameAndForgedFarmIdBeforeAnyToolCanRun() {
        for (String modelOutput : new String[]{
                "{\"toolName\":\"cattle.delete\",\"cattleId\":\"00000000-0000-0000-0000-000000000001\"}",
                "{\"toolName\":\"cattle.get\",\"cattleId\":\"00000000-0000-0000-0000-000000000001\",\"farmId\":\"forged\"}"}) {
            assertThatThrownBy(() -> decoder.decode(wrapper(modelOutput)))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    @Test
    void missingOrMalformedProviderResponseFailsClosed() {
        for (String response : new String[]{"", "{}", "{broken", wrapper("{not-json")}) {
            assertThatThrownBy(() -> decoder.decode(response))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    @Test
    void rejectsDuplicateKeysInProviderEnvelopeAndIntent() {
        String duplicateEnvelope = "{\"candidates\":[]," + wrapper("{\"toolName\":\"none\"}").substring(1);
        assertUnavailable(duplicateEnvelope);
        assertUnavailable(wrapper("{\"toolName\":\"none\",\"toolName\":\"cattle.list\",\"search\":\"BO\"}"));
    }

    @Test
    void rejectsMultipleCandidatesEvenWhenFirstOneIsAllowed() {
        String candidate = "{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"toolName\\\":\\\"none\\\"}\"}]}}";
        assertUnavailable("{\"candidates\":[" + candidate + "," + candidate + "]}");
    }

    @Test
    void limitsProviderResponseByUtf8Bytes() {
        String valid = wrapper("{\"toolName\":\"none\"}");
        String oversized = valid.substring(0, valid.length() - 1)
                + ",\"usageMetadata\":\"" + "é".repeat(33000) + "\"}";
        assertUnavailable(oversized);
    }

    @Test
    void rejectsTrailingJsonAfterProviderEnvelopeOrIntent() {
        assertUnavailable(wrapper("{\"toolName\":\"none\"}") + " {\"candidates\":[]}");
        assertUnavailable(wrapper("{\"toolName\":\"none\"} {\"toolName\":\"cattle.list\"}"));
    }

    private void assertUnavailable(String response) {
        assertThatThrownBy(() -> decoder.decode(response))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private String wrapper(String modelOutput) {
        try {
            return "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":"
                    + new ObjectMapper().writeValueAsString(modelOutput) + "}]}}]}";
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
