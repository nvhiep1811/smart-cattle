package com.smartcattle.core_service.integration.ai.gateway;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CoArenaEvaluationCredentialsTest {
    @Test void rejectsMissingOrBlankCoArenaKeyEvenWhenOpenAiKeyExists() {
        var onlyOpenAi = Map.of("OPENAI_API_KEY", "fixture-openai");
        var blankCoArena = Map.of("OPENAI_API_KEY", "fixture-openai", "COARENA_API_KEY", " ");

        for (var environment : List.of(onlyOpenAi, blankCoArena)) {
            assertThatThrownBy(() -> CoArenaGatewayTestConfig.requireDedicatedApiKey(environment::get))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("COARENA_API_KEY");
        }
    }

    @Test void selectsOnlyTheDedicatedCoArenaKey() {
        var environment = Map.of("OPENAI_API_KEY", "fixture-openai", "COARENA_API_KEY", " fixture-coarena ");
        assertThat(CoArenaGatewayTestConfig.requireDedicatedApiKey(environment::get)).isEqualTo("fixture-coarena");
    }
}
