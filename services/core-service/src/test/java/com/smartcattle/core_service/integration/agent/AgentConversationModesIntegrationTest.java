package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a1_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a1_verify",
        "spring.datasource.hikari.schema=phase3a1_verify"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentConversationModesIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    static class CapturingPlanner implements AgentIntentPlanner {
        private List<String> history = List.of();
        private Runnable onPlan = () -> { };

        @Override public AgentIntent plan(String prompt) { return plan(prompt, List.of()); }

        @Override public AgentIntent plan(String prompt, List<String> priorUserMessages) {
            history = List.copyOf(priorUserMessages);
            onPlan.run();
            if (prompt.equals("unavailable"))
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "raw provider response token-secret");
            return switch (prompt) {
                case "need cow" -> new AgentIntent(ReplyKind.CLARIFICATION, "none", null,
                        null, null, null, null, "OBJECT");
                case "cow sick" -> new AgentIntent(ReplyKind.ADVICE, "none", null,
                        null, null, null, null, null);
                default -> new AgentIntent(ReplyKind.UNSUPPORTED, "none", null,
                        null, null, null, null, null);
            };
        }
    }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary CapturingPlanner modesPlanner() { return new CapturingPlanner(); }
        @Bean @Primary AgentAdviceGenerator modesAdviceGenerator() {
            return request -> new GeneratedAdvice(List.of("Ghi nhận quan sát thực tế."), List.of(), List.of());
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired CapturingPlanner planner;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "modes_" + UUID.randomUUID().toString().replace("-", "");
        String body = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                "Bearer " + data.path("token").asText());
    }

    private UUID conversation(Actor actor) throws Exception {
        String body = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).at("/data/id").asText());
    }

    private JsonNode ask(Actor actor, UUID id, String content, int expected) throws Exception {
        String body = mvc.perform(post("/agent/conversations/" + id + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .header("Accept-Language", "vi")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    @Test
    void followUpUsesOnlyOwnedUserTextWithoutRawToolResults() throws Exception {
        Actor owner = owner();
        UUID first = conversation(owner);
        UUID other = conversation(owner);
        ask(owner, first, "need cow", 201);
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_result) "
                        + "VALUES (?,?,?,'ASSISTANT','Safe response',?::jsonb)",
                UUID.randomUUID(), first, owner.farm(), "{\"secret\":\"tool-secret\"}");
        ask(owner, other, "other-conversation-secret", 201);
        ask(owner, first, "follow up", 201);
        assertThat(planner.history).contains("need cow").doesNotContain("other-conversation-secret");
        assertThat(String.join(" ", planner.history)).doesNotContain("tool-secret");
    }

    @Test
    void englishSystemExchangeReplaysUnchangedWhenTheClientSwitchesLanguage() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String key = AgentRetryTestFixtures.key();
        String saved = null;
        for (String language : List.of("en", "vi")) {
            String response = mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                    .header("Idempotency-Key", key).header("Accept-Language", language)
                    .with(request -> { request.setRemoteAddr(owner.user().toString()); return request; })
                    .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                    .contentType("application/json").content(json.writeValueAsString(Map.of("content", "need cow"))))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            var data = json.readTree(response).path("data");
            assertThat(data.path("content").asText()).isEqualTo("Please specify the subject (cattle, schedule or record) so I can help accurately.");
            if (saved == null) saved = data.path("id").asText();
            else assertThat(data.path("id").asText()).isEqualTo(saved);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isEqualTo(2);
    }

    @Test
    void adviceAndClarificationAreSafeDistinctKinds() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        JsonNode clarification = ask(owner, id, "need cow", 201).path("data");
        assertThat(clarification.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(clarification.path("content").asText()).contains("đối tượng");
        JsonNode advice = ask(owner, id, "cow sick", 201).path("data");
        assertThat(advice.path("kind").asText()).isEqualTo("ADVICE");
        assertThat(advice.path("content").asText()).contains("tham khảo", "bác sĩ thú y");
        assertThat(advice.path("toolName").isNull()).isTrue();
    }

    @Test
    void revocationDuringPlannerCannotPersistAnAnswer() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        planner.onPlan = () -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farm(), owner.user());
            entityManager.clear();
        };
        try {
            ask(owner, id, "follow up", 403);
        } finally {
            planner.onPlan = () -> { };
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, id)).isZero();
    }

    @Test
    void revocationDuringPlannerFailureCannotPersistFailureExchange() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        planner.onPlan = () -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farm(), owner.user());
            entityManager.clear();
        };
        try {
            ask(owner, id, "unavailable", 403);
        } finally {
            planner.onPlan = () -> { };
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, id)).isZero();
    }

    @Test
    void providerFailureStoresOnlySafeFailureExchange() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        JsonNode error = ask(owner, id, "unavailable", 503);
        assertThat(error.toString()).doesNotContain("token-secret", "raw provider response");
        List<Map<String, Object>> messages = jdbc.queryForList(
                "SELECT role,content,reply_kind,tool_result,source_refs FROM agent_messages "
                        + "WHERE conversation_id=? ORDER BY created_at,id", id);
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).get("role")).isEqualTo("USER");
        assertThat(messages.get(1).get("role")).isEqualTo("ASSISTANT");
        assertThat(messages.get(1).get("reply_kind")).isEqualTo("FAILURE");
        assertThat(messages.get(1).get("content").toString())
                .doesNotContain("token-secret", "raw provider response");
        assertThat(messages.get(1).get("tool_result")).isNull();
        assertThat(messages.get(1).get("source_refs")).isNull();
    }

    @Test
    void unsupportedCreatesNoProposal() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        JsonNode unsupported = ask(owner, id, "delete farm", 201).path("data");
        assertThat(unsupported.path("kind").asText()).isEqualTo("UNSUPPORTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?",
                Integer.class, id)).isZero();
    }

    @Test
    void credentialLikeTextIsNotForwardedToPlanner() throws Exception {
        Actor owner = owner();
        UUID id = conversation(owner);
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                        + "VALUES (?,?,?,'USER',?)", UUID.randomUUID(), id, owner.farm(),
                "api_key=prior-secret-value");
        ask(owner, id, "follow up", 201);
        assertThat(String.join(" ", planner.history)).doesNotContain("prior-secret-value");
        Integer before = jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, id);
        ask(owner, id, "Bearer current-secret-value", 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, id)).isEqualTo(before);
    }
}
