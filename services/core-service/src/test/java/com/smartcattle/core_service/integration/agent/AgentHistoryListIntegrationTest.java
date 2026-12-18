package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "APP_AGENT_ACTIONS_ENABLED=true")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class AgentHistoryListIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final AtomicInteger IP_SEQUENCE = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    record Actor(String token, UUID farmId, UUID userId) { }

    private RequestPostProcessor uniqueIp() {
        return request -> { request.setRemoteAddr("203.0.113." + IP_SEQUENCE.incrementAndGet()); return request; };
    }

    private Actor owner() throws Exception {
        String name = "agenthistory_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private MockHttpServletRequestBuilder as(Actor actor, MockHttpServletRequestBuilder request) {
        return request.with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                .header("X-Farm-Id", actor.farmId());
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(as(actor, post("/agent/conversations")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private UUID cattle(Actor actor) throws Exception {
        String response = mvc.perform(as(actor, post("/cattle"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "HISTORY-" + UUID.randomUUID(),
                                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private UUID propose(Actor actor, UUID conversationId, UUID cattleId) throws Exception {
        String response = mvc.perform(as(actor, post("/agent/conversations/" + conversationId + "/action-proposals"))
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("cattleId", cattleId, "taskContent", "Tắm ve",
                                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                                "priority", "NORMAL", "durationMinutes", 30))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/proposalId").asText());
    }

    private JsonNode list(Actor actor, String path) throws Exception {
        String response = mvc.perform(as(actor, get(path)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    @Test
    void proposalListFollowsPublicLifecycleConversationFilterAndToolRole() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversationId = conversation(owner);
        UUID emptyConversation = conversation(owner);
        UUID cattleId = cattle(owner);
        UUID rejected = propose(owner, conversationId, cattleId);
        UUID expired = propose(owner, conversationId, cattleId);
        UUID pending = propose(owner, conversationId, cattleId);
        jdbc.update("UPDATE agent_action_proposals SET expires_at=clock_timestamp()-interval '1 minute' WHERE id=?", expired);
        mvc.perform(as(owner, post("/agent/action-proposals/" + rejected + "/reject"))).andExpect(status().isOk());

        JsonNode all = list(owner, "/agent/action-proposals");
        assertThat(all.at("/page/totalElements").asLong()).isEqualTo(3);
        assertThat(all.at("/items/0/proposal/proposalId").asText()).isEqualTo(pending.toString());
        assertThat(all.at("/items/0/proposal/toolName").asText()).isEqualTo("care_schedule.create");
        assertThat(all.at("/items/0/createdAt").isTextual()).isTrue();
        assertThat(all.at("/items/0/decidedAt").isNull()).isTrue();

        JsonNode onlyPending = list(owner, "/agent/action-proposals?status=PENDING");
        assertThat(onlyPending.at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(onlyPending.at("/items/0/proposal/proposalId").asText()).isEqualTo(pending.toString());

        JsonNode onlyExpired = list(owner, "/agent/action-proposals?status=EXPIRED");
        assertThat(onlyExpired.at("/items/0/proposal/proposalId").asText()).isEqualTo(expired.toString());
        assertThat(onlyExpired.at("/items/0/proposal/confirmationStatus").asText()).isEqualTo("EXPIRED");

        JsonNode onlyRejected = list(owner, "/agent/action-proposals?status=REJECTED&conversationId=" + conversationId);
        assertThat(onlyRejected.at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(onlyRejected.at("/items/0/decidedAt").isTextual()).isTrue();

        assertThat(list(owner, "/agent/action-proposals?conversationId=" + emptyConversation)
                .at("/page/totalElements").asLong()).isZero();
        assertThat(list(other, "/agent/action-proposals").at("/page/totalElements").asLong()).isZero();
        mvc.perform(as(owner, get("/agent/action-proposals?status=SUCCEEDED"))).andExpect(status().isBadRequest());

        // A demoted creator keeps member-tool visibility only, mirroring requireToolRole.
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                owner.farmId(), owner.userId());
        entityManager.clear();
        assertThat(list(owner, "/agent/action-proposals").at("/page/totalElements").asLong()).isZero();
    }
}
