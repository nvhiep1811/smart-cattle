package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=agent_history_off_verify",
        "spring.jpa.properties.hibernate.default_schema=agent_history_off_verify",
        "spring.datasource.hikari.schema=agent_history_off_verify",
        "APP_AGENT_ACTIONS_ENABLED=false"})
@AutoConfigureMockMvc
@Transactional
class AgentHistoryListDisabledIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void proposalListFollowsActionSwitchWhileConversationListStaysReadable() throws Exception {
        String name = "history_off_" + UUID.randomUUID().toString().replace("-", "");
        String registration = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode user = json.readTree(registration).path("data");
        String token = user.path("token").asText();
        String farmId = user.at("/user/memberships/0/farmId").asText();

        mvc.perform(get("/agent/action-proposals")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/agent/conversations")
                        .header("Authorization", "Bearer " + token).header("X-Farm-Id", farmId))
                .andExpect(status().isOk());
    }
}
