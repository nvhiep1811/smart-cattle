package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a1_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a1_verify",
        "spring.datasource.hikari.schema=phase3a1_verify"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentReadOnlyIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner agentIntentPlannerFixture() {
            return message -> {
                if (message.startsWith("get ")) return new AgentIntent("cattle.get", message.substring(4), null);
                if (message.startsWith("list ")) return new AgentIntent("cattle.list", null, message.substring(5));
                if (message.startsWith("growth ")) return new AgentIntent("cattle.growth", message.substring(7), null);
                if (message.equals("mutate")) return new AgentIntent("cattle.delete", null, null);
                if (message.equals("unavailable")) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
                return new AgentIntent("none", null, null);
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    record Actor(String token, UUID farmId, UUID userId) { }

    private RequestPostProcessor uniqueIp() {
        return request -> { request.setRemoteAddr("agent-read-" + UUID.randomUUID()); return request; };
    }

    private Actor owner() throws Exception {
        String name = "agent_" + UUID.randomUUID().toString().replace("-", "");
        String body = json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", name));
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    @Test
    void conversationBelongsOnlyToItsActiveMemberAndFarm() throws Exception {
        Actor first = owner();
        Actor second = owner();
        String createResponse = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.farmId").value(first.farmId().toString()))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(createResponse).at("/data/id").asText();
        assertThat(id).isNotBlank();

        mvc.perform(get("/agent/conversations/" + id)
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id));
        mvc.perform(get("/agent/conversations/" + id)
                        .header("Authorization", "Bearer " + second.token())
                        .header("X-Farm-Id", second.farmId()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/agent/conversations/" + id)
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", second.farmId()))
                .andExpect(status().isForbidden());

        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", first.farmId());
        entityManager.clear();
        mvc.perform(get("/agent/conversations/" + id)
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isForbidden());
    }

    @Test
    void theConversationListIsTitledByItsFirstQuestion() throws Exception {
        Actor owner = owner();
        String empty = createConversation(owner);
        String asked = createConversation(owner);
        ask(owner, asked, "list first question", 201);
        ask(owner, asked, "list second question", 201);

        String response = mvc.perform(get("/agent/conversations")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Map<String, JsonNode> byId = new java.util.HashMap<>();
        json.readTree(response).at("/data/items").forEach(item -> byId.put(item.path("id").asText(), item));
        assertThat(byId.get(asked).path("title").asText()).isEqualTo("list first question");
        // Untitled conversations show the localized default label; no Accept-Language falls back to English.
        assertThat(byId.get(empty).path("title").asText()).isEqualTo("Conversation");
    }

    private String createConversation(Actor owner) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).at("/data/id").asText();
    }

    private JsonNode ask(Actor owner, String conversationId, String content, int expectedStatus) throws Exception {
        String response = mvc.perform(post("/agent/conversations/" + conversationId + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private String cattle(Actor owner, String code) throws Exception {
        String response = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman", "sex", "MALE",
                                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                                "purchasePrice", 1000, "initialWeightKg", 200,
                                "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).at("/data/id").asText();
    }

    @Test
    void readToolReturnsScopedCattleAndStoresUserThenAssistantMessage() throws Exception {
        Actor owner = owner();
        String cattleId = cattle(owner, "AGENT-COW");
        String conversation = createConversation(owner);

        JsonNode result = ask(owner, conversation, "get " + cattleId, 201);
        assertThat(result.at("/data/toolName").asText()).isEqualTo("cattle.get");
        assertThat(result.at("/data/data/id").asText()).isEqualTo(cattleId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, UUID.fromString(conversation))).isEqualTo(2);

        String history = mvc.perform(get("/agent/conversations/" + conversation)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode messages = json.readTree(history).at("/data/messages");
        assertThat(messages.size()).isEqualTo(2);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("USER");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("ASSISTANT");
        assertThat(messages.get(1).at("/data/id").asText()).isEqualTo(cattleId);
    }

    @Test
    void workerCanReadOwnFarmCattleButOwnerCannotOpenWorkersPrivateConversation() throws Exception {
        Actor owner = owner();
        Actor worker = owner();
        String cattleId = cattle(owner, "WORKER-COW");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), worker.userId());
        entityManager.clear();

        String response = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String conversation = json.readTree(response).at("/data/id").asText();
        String answer = mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", owner.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "get " + cattleId))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(answer).at("/data/data/id").asText()).isEqualTo(cattleId);

        mvc.perform(get("/agent/conversations/" + conversation)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isNotFound());
    }

    @Test
    void unauthorizedReadsStoreNothingWhilePlannerFailureStoresOnlySafeFailure() throws Exception {
        Actor first = owner();
        Actor second = owner();
        String otherCattle = cattle(second, "OTHER-FARM");
        String conversation = createConversation(first);

        ask(first, conversation, "get " + otherCattle, 404);
        ask(first, conversation, "mutate", 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, UUID.fromString(conversation))).isZero();
        ask(first, conversation, "unavailable", 503);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, UUID.fromString(conversation))).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reply_kind FROM agent_messages "
                        + "WHERE conversation_id=? AND role='ASSISTANT'", String.class,
                UUID.fromString(conversation))).isEqualTo("FAILURE");
    }

    @Test
    void readOnlyExchangeAt99MessagesDoesNotExceedConversationLimit() throws Exception {
        Actor actor = owner();
        String conversation = createConversation(actor);
        UUID conversationId = UUID.fromString(conversation);
        for (int i = 0; i < 99; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                            + "VALUES (?,?,?,'USER','existing')",
                    UUID.randomUUID(), conversationId, actor.farmId());
        }
        ask(actor, conversation, "hello", 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversationId)).isEqualTo(99);
    }
}
