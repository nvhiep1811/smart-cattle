package com.smartcattle.core_service.integration.notifications;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationLocalizationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test void newEventsLocalizeWithoutChangingHistoryAndReadRemainsIdempotent() throws Exception {
        String name = "locale_" + UUID.randomUUID().toString().replace("-", "");
        var result = mvc.perform(post("/test/farms").with(request -> { request.setRemoteAddr(name); return request; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var actor = json.readTree(result).path("data");
        UUID farm = UUID.fromString(actor.at("/user/memberships/0/farmId").asText());
        UUID user = UUID.fromString(actor.at("/user/id").asText());
        String bearer = "Bearer " + actor.path("token").asText();
        UUID event = UUID.randomUUID(), legacy = UUID.randomUUID();
        jdbc.update("INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,event_code) VALUES(?,?,?,'WORK','Original title','Original content','NORMAL','WORK_ASSIGNED')", event, user, farm);
        jdbc.update("INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority) VALUES(?,?,?,'WORK','Legacy original','Legacy content','NORMAL')", legacy, user, farm);
        for (String language : new String[] { "en", "vi" }) {
            String response = mvc.perform(get("/notifications").header("Authorization", bearer).header("X-Farm-Id", farm)
                    .header("Accept-Language", language)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var rows = json.readTree(response).at("/data/items");
            assertThat(rows.size()).isEqualTo(2);
            for (var row : rows) {
                if (row.path("id").asText().equals(event.toString())) {
                    assertThat(row.path("title").asText()).isEqualTo(language.equals("en") ? "Task assigned" : "Công việc được phân công");
                    assertThat(row.path("eventCode").asText()).isEqualTo("WORK_ASSIGNED");
                } else assertThat(row.path("title").asText()).isEqualTo("Legacy original");
            }
        }
        String route = "/notifications/" + event + "/read";
        String first = mvc.perform(patch(route).header("Authorization", bearer).header("X-Farm-Id", farm).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.title").value("Task assigned")).andReturn().getResponse().getContentAsString();
        String second = mvc.perform(patch(route).header("Authorization", bearer).header("X-Farm-Id", farm).header("Accept-Language", "vi"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.title").value("Công việc được phân công")).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).at("/data/readAt")).isEqualTo(json.readTree(second).at("/data/readAt"));
        assertThat(jdbc.queryForObject("SELECT title FROM notifications WHERE id=?", String.class, event)).isEqualTo("Original title");
        assertThat(jdbc.queryForObject("SELECT event_code FROM notifications WHERE id=?", String.class, legacy)).isNull();
    }
}
