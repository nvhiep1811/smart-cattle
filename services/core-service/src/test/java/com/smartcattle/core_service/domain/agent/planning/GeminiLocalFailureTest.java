package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GeminiLocalFailureTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void localSerializationFailureStillAllowsNoDispatchQuotaRefund(boolean draft) throws Exception {
        ObjectMapper json = mock(ObjectMapper.class);
        when(json.writeValueAsString(any())).thenThrow(new JsonProcessingException("PRIVATE_ENCODING_DETAIL") { });
        HttpClient http = mock(HttpClient.class);
        URI endpoint = URI.create("http://127.0.0.1:1/generate");
        Supplier<?> call = draft
                ? () -> new GeminiActionDraftPlanner(json, new GeminiActionDraftDecoder(),
                        "test-key", "test-model", http, endpoint).plan("Find cattle")
                : () -> new GeminiIntentPlanner(json, new GeminiIntentDecoder(new ObjectMapper()),
                        "test-key", "test-model", http, endpoint).plan("Find cattle");
        assertThatThrownBy(call::get).isInstanceOfSatisfying(AiProviderFailure.class, error -> {
            assertThat(error.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
            assertThat(error.getCause()).isNull();
            assertThat(error.getMessage()).doesNotContain("PRIVATE");
        });
        verifyNoInteractions(http);
    }
}
