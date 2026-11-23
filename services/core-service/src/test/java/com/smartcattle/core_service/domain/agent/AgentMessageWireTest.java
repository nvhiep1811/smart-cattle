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
        assertThat(encoded.has("suggestedAction")).isFalse();
    }

    @Test
    void suggestedActionIsOmittedWhenNullAndMinimalWhenPresent() throws Exception {
        UUID sourceId = UUID.randomUUID();
        AgentDtos.Message withSuggestion = new AgentDtos.Message(UUID.randomUUID(), "ASSISTANT",
                "Retrieved cattle profile.", "cattle.get", java.util.Map.of("code", "B-1"),
                AgentDtos.ReplyKind.READ, java.util.List.of(), Instant.EPOCH,
                new AgentDtos.SuggestedAction("care_schedule.create", sourceId));

        JsonNode encoded = json.readTree(json.writeValueAsString(withSuggestion));

        assertThat(encoded.has("suggestedAction")).isTrue();
        assertThat(encoded.at("/suggestedAction/toolName").asText()).isEqualTo("care_schedule.create");
        assertThat(encoded.at("/suggestedAction/sourceMessageId").asText()).isEqualTo(sourceId.toString());
        assertThat(encoded.path("suggestedAction").has("draftPrompt")).isFalse();
    }
}
