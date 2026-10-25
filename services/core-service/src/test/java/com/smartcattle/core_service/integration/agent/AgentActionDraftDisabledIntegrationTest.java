package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a3b_disabled_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a3b_disabled_verify",
        "spring.datasource.hikari.schema=phase3a3b_disabled_verify",
        "APP_AGENT_ACTIONS_ENABLED=false"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentActionDraftDisabledIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void disabledActionDraftCannotPersistMessagesOrProposal() throws Exception {
        String name = "draft_disabled_" + UUID.randomUUID().toString().replace("-", "");
        String onboarding = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(onboarding).path("data");
        String token = data.path("token").asText();
        UUID farm = UUID.fromString(data.at("/user/memberships/0/farmId").asText());
        String conversationResponse = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr("disabled-" + UUID.randomUUID()); return request; })
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farm))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID conversation = UUID.fromString(json.readTree(conversationResponse).at("/data/id").asText());
        mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("disabled-" + UUID.randomUUID()); return request; })
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                        .contentType("application/json").content("{\"content\":\"Vệ sinh BO-01 ngày mai\"}"))
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
    }
}
