package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a2_disabled_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a2_disabled_verify",
        "spring.datasource.hikari.schema=phase3a2_disabled_verify",
        "APP_AGENT_ACTIONS_ENABLED=false"})
@AutoConfigureMockMvc
@Transactional
class AgentActionProposalDisabledIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void allActionRoutesReturnUnavailableWhileReadOnlyConversationRemainsAvailable() throws Exception {
        String name = "disabled_agent_" + UUID.randomUUID().toString().replace("-", "");
        String registration = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode user = json.readTree(registration).path("data");
        String token = user.path("token").asText();
        String farmId = user.at("/user/memberships/0/farmId").asText();
        String conversation = mvc.perform(post("/agent/conversations")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String conversationId = json.readTree(conversation).at("/data/id").asText();
        String proposalId = UUID.randomUUID().toString();

        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/reject")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/agent/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals", Integer.class)).isZero();
    }
}
