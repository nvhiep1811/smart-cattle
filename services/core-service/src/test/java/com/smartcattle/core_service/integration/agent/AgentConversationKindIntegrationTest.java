package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository;
import com.smartcattle.core_service.domain.agent.dialogue.AgentReadPresentation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a1_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a1_verify",
        "spring.datasource.hikari.schema=phase3a1_verify"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentConversationKindIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner agentIntentPlannerFixture() {
            return message -> new AgentIntent("cattle.get", message.substring(4), null);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired AgentConversationRepository conversations;

    @Test
    void legacyRowsKeepNullKindAndNewReadRowsCarryKindAndSources() throws Exception {
        String name = "kind_" + UUID.randomUUID().toString().replace("-", "");
        String registration = mvc.perform(post("/test/farms")
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode account = json.readTree(registration).path("data");
        String token = account.path("token").asText();
        UUID farmId = UUID.fromString(account.at("/user/memberships/0/farmId").asText());

        String cattleResponse = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Farm-Id", farmId)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "KIND-COW", "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String cattleId = json.readTree(cattleResponse).at("/data/id").asText();

        String created = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(farmId.toString()); return request; })
                        .header("Authorization", "Bearer " + token)
                        .header("X-Farm-Id", farmId))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID conversationId = UUID.fromString(json.readTree(created).at("/data/id").asText());
        jdbc.update("""
                INSERT INTO agent_messages(id, conversation_id, farm_id, role, content)
                VALUES (?, ?, ?, 'ASSISTANT', 'Legacy explanation')
                """, UUID.randomUUID(), conversationId, farmId);
        entityManager.clear();

        String sent = mvc.perform(post("/agent/conversations/" + conversationId + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Farm-Id", farmId)
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "get " + cattleId))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode current = json.readTree(sent).path("data");
        assertThat(current.path("toolName").asText()).isEqualTo("cattle.get");
        assertThat(current.at("/data/id").asText()).isEqualTo(cattleId);
        assertThat(current.path("kind").asText()).isEqualTo("READ");
        assertThat(current.path("sources").size()).isEqualTo(1);
        assertThat(current.at("/sources/0/resourceId").asText()).isEqualTo(cattleId);

        String fetched = mvc.perform(get("/agent/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Farm-Id", farmId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode history = json.readTree(fetched).at("/data/messages");
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.get(0).path("content").asText()).isEqualTo("Legacy explanation");
        assertThat(history.get(0).has("kind")).isTrue();
        assertThat(history.get(0).path("kind").isNull()).isTrue();
        assertThat(history.get(2).path("kind").asText()).isEqualTo("READ");

        Map<String, Object> storedMeta = jdbc.queryForMap(
                "SELECT reply_locale, presentation_version, suggested_action FROM agent_messages WHERE id=?",
                UUID.fromString(current.path("id").asText()));
        assertThat(storedMeta.get("reply_locale")).isEqualTo("en");
        assertThat(((Number) storedMeta.get("presentation_version")).intValue())
                .isEqualTo(AgentReadPresentation.COMPOSED_VERSION);
        assertThat(storedMeta.get("suggested_action")).isNull();
    }

    @Test
    void invalidSourceRefsCannotGrowStoredResult() throws Exception {
        String name = "sources_" + UUID.randomUUID().toString().replace("-", "");
        String registration = mvc.perform(post("/test/farms")
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode account = json.readTree(registration).path("data");
        UUID farmId = UUID.fromString(account.at("/user/memberships/0/farmId").asText());
        UUID userId = UUID.fromString(account.at("/user/id").asText());
        UUID conversationId = conversations.create(farmId, userId).id();
        SourceRef source = new SourceRef("CATTLE", UUID.randomUUID());

        assertThatThrownBy(() -> conversations.saveExchange(farmId, userId, conversationId,
                "get cattle", new AgentTurn(ReplyKind.READ, "cattle.get", "Found.", Map.of("id", source.resourceId()),
                        Collections.nCopies(11, source))))
                .isInstanceOf(AppException.class).hasMessageContaining("Invalid agent sources");
        assertThatThrownBy(() -> conversations.saveExchange(farmId, userId, conversationId,
                "get cattle", new AgentTurn(ReplyKind.READ, "cattle.get", "Found.",
                        "x".repeat(30001), List.of(source))))
                .isInstanceOf(AppException.class).hasMessageContaining("Agent result is too large");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversationId)).isZero();
    }
}
