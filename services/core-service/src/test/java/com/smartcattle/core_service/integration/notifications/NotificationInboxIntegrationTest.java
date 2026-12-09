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
import static org.hamcrest.Matchers.containsInAnyOrder;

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
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), b.user(), a.farm());
        entities.clear();
        mvc.perform(get("/notifications").header("Authorization", b.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(patch("/notifications/" + id + "/read").header("Authorization", b.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isNotFound());
    }

    @Test void ownerInboxesShareOnePlanNotificationAndKeepOtherItemsInTheirFarm() throws Exception {
        var owner = actor();
        var otherOwner = actor();
        UUID secondFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Second inbox farm')", secondFarm);
        jdbc.update("""
                INSERT INTO farm_memberships(id,user_id,farm_id,farm_role)
                VALUES (?,?,?,'FARM_OWNER'), (?,?,?,'FIELD_WORKER')
                """, UUID.randomUUID(), owner.user(), secondFarm,
                UUID.randomUUID(), otherOwner.user(), secondFarm);
        UUID plan = planNotification(owner);
        UUID workAtFirstFarm = notification(owner, owner.farm());
        UUID workAtSecondFarm = notification(owner, secondFarm);
        String planRead = "/notifications/" + plan + "/read";

        mvc.perform(get("/notifications?unreadOnly=true").header("Authorization", owner.bearer())
                .header("X-Farm-Id", secondFarm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[*].id").value(containsInAnyOrder(plan.toString(), workAtSecondFarm.toString())));
        mvc.perform(get("/notifications?size=1").header("Authorization", owner.bearer()).header("X-Farm-Id", secondFarm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get("/notifications").header("Authorization", otherOwner.bearer()).header("X-Farm-Id", secondFarm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(patch(planRead).header("Authorization", otherOwner.bearer()).header("X-Farm-Id", secondFarm))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/notifications/" + workAtFirstFarm + "/read").header("Authorization", owner.bearer())
                .header("X-Farm-Id", secondFarm)).andExpect(status().isNotFound());
        mvc.perform(get("/notifications").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(patch(planRead).header("Authorization", owner.bearer())).andExpect(status().isNotFound());

        String readAt = json.readTree(mvc.perform(patch(planRead).header("Authorization", owner.bearer())
                .header("X-Farm-Id", secondFarm)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.farmId").value(owner.farm().toString()))
                .andReturn().getResponse().getContentAsString()).at("/data/readAt").asText();
        assertThat(readAt).isNotBlank();
        mvc.perform(patch(planRead).header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.readAt").value(readAt));
        mvc.perform(get("/notifications?unreadOnly=true").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(workAtFirstFarm.toString()));
        mvc.perform(get("/notifications?unreadOnly=true").header("Authorization", owner.bearer())
                .header("X-Farm-Id", secondFarm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(workAtSecondFarm.toString()));
    }

    @Test void formerOwnerCannotReadTheirPlanNotificationAsAWorkerEvenAtTheAnchorFarm() throws Exception {
        var actor = actor();
        UUID plan = planNotification(actor);
        UUID work = notification(actor, actor.farm());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE user_id=? AND farm_id=?",
                actor.user(), actor.farm());
        entities.clear();

        mvc.perform(get("/notifications").header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(work.toString()));
        mvc.perform(patch("/notifications/" + plan + "/read").header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isNotFound());
    }

    private UUID planNotification(Actor owner) {
        UUID id = UUID.randomUUID();
        assertThat(jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,event_code)
                SELECT ?,owner_user_id,?,'SYSTEM','Ân hạn','Gói đã vào ân hạn','NORMAL',
                    'OWNER_PLAN_TERM',id,'SUBSCRIPTION_GRACE_STARTED'
                FROM owner_plan_terms WHERE owner_user_id=?
                """, id, owner.farm(), owner.user())).isEqualTo(1);
        return id;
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
