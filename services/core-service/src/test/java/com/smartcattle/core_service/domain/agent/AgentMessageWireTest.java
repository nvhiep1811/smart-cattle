package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.api.AgentDtos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AgentMessageWireTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void legacyAssistantMessageHasExplicitNullKindAndSources() throws Exception {
        AgentDtos.Message old = new AgentDtos.Message(UUID.randomUUID(), "ASSISTANT",
                "Legacy explanation", null, null, Instant.EPOCH);

        JsonNode encoded = json.readTree(json.writeValueAsString(old));

        assertThat(encoded.path("content").asText()).isEqualTo("Legacy explanation");
        assertThat(encoded.has("kind")).isTrue();
        assertThat(encoded.path("kind").isNull()).isTrue();
        assertThat(encoded.has("sources")).isTrue();
        assertThat(encoded.path("sources").isNull()).isTrue();
    }
}
