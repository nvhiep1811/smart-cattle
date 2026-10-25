package com.smartcattle.core_service.integration.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import java.util.UUID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class NotificationInboxIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;
    record Actor(UUID user, UUID farm, String bearer) {}
    private Actor actor() throws Exception {
        String name = "inbox_" + UUID.randomUUID().toString().replace("-", "");
        String body = json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", "Inbox farm"));
        JsonNode result = json.readTree(mvc.perform(post("/test/farms").with(r -> {r.setRemoteAddr(name); return r;})
                .contentType("application/json").content(body)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(result.path("user").path("id").asText()),
                UUID.fromString(result.path("user").path("memberships").get(0).path("farmId").asText()),
                "Bearer " + result.path("token").asText());
    }
    private UUID notification(Actor actor, UUID farm) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority) VALUES(?,?,?,'WORK','Công việc','Kiểm tra đàn bò','NORMAL')",
                id, actor.user(), farm);
        return id;
    }
    @Test void emptyInboxRequiresAuthenticationAndValidPagination() throws Exception {
        var a = actor();
        mvc.perform(get("/notifications").header("Authorization", a.bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(get("/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(get("/notifications?size=51").header("Authorization", a.bearer())).andExpect(status().isBadRequest());
    }
    @Test void separatesRecipientsAndPlatformFromFarmInbox() throws Exception {
        var a = actor(); var b = actor();
        notification(a, a.farm()); notification(a, null); notification(b, b.farm());
        mvc.perform(get("/notifications").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1));
        mvc.perform(get("/notifications").header("Authorization", a.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].farmId").isEmpty());
        mvc.perform(get("/notifications").header("Authorization", a.bearer()).header("X-Farm-Id", b.farm()))
                .andExpect(status().isForbidden());
    }
    @Test void readIsIdempotentAndRemovesItemFromUnreadFilter() throws Exception {
        var a = actor(); UUID id = notification(a, a.farm());
        String route = "/notifications/" + id + "/read";
        String first = mvc.perform(patch(route).header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String second = mvc.perform(patch(route).header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).path("data").path("readAt").asText()).isNotBlank()
                .isEqualTo(json.readTree(second).path("data").path("readAt").asText());
        mvc.perform(get("/notifications?unreadOnly=true").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
    }
    @Test void preservesHistoricalReadTimeAndPaginatesStableOrder() throws Exception {
        var a = actor(); UUID older = notification(a, a.farm()); UUID newer = notification(a, a.farm());
        jdbc.update("UPDATE notifications SET sent_at='2026-01-01T00:00:00Z',read_at='2026-01-02T00:00:00Z' WHERE id=?", older);
        jdbc.update("UPDATE notifications SET sent_at='2026-01-03T00:00:00Z' WHERE id=?", newer);
        mvc.perform(patch("/notifications/" + older + "/read").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.readAt").value("2026-01-02T00:00:00Z"));
        mvc.perform(get("/notifications?size=1&page=0").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(newer.toString()))
                .andExpect(jsonPath("$.data.page.totalElements").value(2));
        mvc.perform(get("/notifications?size=1&page=1").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(older.toString()));
    }
    @Test void sameFarmMemberCannotReadAnotherRecipientsNotification() throws Exception {
        var a = actor(); var b = actor(); UUID id = notification(a, a.farm());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER',farm_id=? WHERE user_id=?", a.farm(), b.user());
        entities.clear();
        mvc.perform(get("/notifications").header("Authorization", b.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(patch("/notifications/" + id + "/read").header("Authorization", b.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isNotFound());
    }
    @Test void cannotMarkAnotherRecipientOrWrongScopeOrDisabledMembership() throws Exception {
        var a = actor(); var b = actor(); UUID id = notification(a, a.farm());
        mvc.perform(patch("/notifications/" + id + "/read").header("Authorization", b.bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/notifications/" + id + "/read").header("Authorization", a.bearer()))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE user_id=?", a.user()); entities.clear();
        mvc.perform(patch("/notifications/" + id + "/read").header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isForbidden());
    }
}
