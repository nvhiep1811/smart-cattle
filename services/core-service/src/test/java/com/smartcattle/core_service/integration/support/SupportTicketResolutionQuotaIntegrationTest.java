package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rating on accept, resolution timestamps, auto-close job and member creation quota. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SupportTicketResolutionQuotaIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired SupportTicketWorkflowService workflow;
    private UUID farm;
    private UUID ticket;
    private User creator;
    private User admin;
    private final String ip = "test_support_resolution_" + UUID.randomUUID();

    private User actor(boolean isAdmin) {
        String name = "resolution_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(isAdmin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        creator = actor(false);
        admin = actor(true);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Resolution fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, creator.getId());
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'Test','Help','OTHER','NORMAL')",
                ticket, farm, creator.getId());
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
        return request.header("Authorization", "Bearer " + tokens.generateToken(user))
                .with(r -> { r.setRemoteAddr(ip); return r; });
    }

    private ResultActions transition(UUID id, String target, long version) throws Exception {
        return mvc.perform(auth(patch("/admin/support-tickets/{id}/status", id), admin).contentType("application/json")
                .content(json.writeValueAsString(Map.of("status", target, "expectedVersion", version))));
    }

    /** OPEN(v0) → IN_PROGRESS(v1) → RESOLVED(v2). */
    private void resolve(UUID id) throws Exception {
        long version = jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, id);
        transition(id, "IN_PROGRESS", version).andExpect(status().isOk());
        transition(id, "RESOLVED", version + 1).andExpect(status().isOk());
    }

    private ResultActions accept(Map<String, Object> body) throws Exception {
        return mvc.perform(auth(post("/support-tickets/{id}/accept", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(body)));
    }

    private JsonNode detail() throws Exception {
        String body = mvc.perform(auth(get("/support-tickets/{id}", ticket), creator).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("data");
    }

    private ResultActions create(String key) throws Exception {
        return mvc.perform(auth(post("/support-tickets"), creator).header("X-Farm-Id", farm).header("Idempotency-Key", key)
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "title", "Ticket " + key, "content", "Cần hỗ trợ", "category", "OTHER", "priority", "NORMAL"))));
    }

    @Test void resolvingSetsAutoCloseDeadlineAndAcceptStoresRating() throws Exception {
        resolve(ticket);
        JsonNode resolved = detail();
        Instant resolvedAt = Instant.parse(resolved.path("resolvedAt").asText());
        assertThat(Duration.between(resolvedAt, Instant.parse(resolved.path("autoCloseAt").asText()))).isEqualTo(Duration.ofHours(72));
        assertThat(resolved.path("closedAt").isNull()).isTrue();

        Map<String, Object> body = new HashMap<>(Map.of("expectedVersion", 2, "rating", 4, "comment", "  Xử lý nhanh  "));
        accept(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closeReason").value("MEMBER_ACCEPTED"))
                .andExpect(jsonPath("$.data.rating").value(4))
                .andExpect(jsonPath("$.data.ratingComment").value("Xử lý nhanh"))
                .andExpect(jsonPath("$.data.autoCloseAt").isEmpty());
        JsonNode closed = detail();
        assertThat(closed.path("closedAt").isNull()).isFalse();
        // Closing keeps the resolution time so the history still shows when it was solved.
        assertThat(Instant.parse(closed.path("resolvedAt").asText())).isEqualTo(resolvedAt);
        // A second decision on a closed ticket is refused and does not rewrite the rating.
        accept(Map.of("expectedVersion", 3, "rating", 1)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT rating FROM support_tickets WHERE id=?", Integer.class, ticket)).isEqualTo(4);
    }

    @Test void ratingIsOptionalButValidated() throws Exception {
        resolve(ticket);
        accept(Map.of("expectedVersion", 2, "comment", "Không chấm sao")).andExpect(status().isBadRequest());
        accept(Map.of("expectedVersion", 2, "rating", 6)).andExpect(status().isBadRequest());
        accept(Map.of("expectedVersion", 2, "rating", 0)).andExpect(status().isBadRequest());
        accept(Map.of("expectedVersion", 2)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closeReason").value("MEMBER_ACCEPTED"))
                .andExpect(jsonPath("$.data.rating").isEmpty());
    }

    @Test void reopenPathsClearResolutionAndAdminCloseIsRecorded() throws Exception {
        resolve(ticket);
        mvc.perform(auth(post("/support-tickets/{id}/reopen", ticket), creator).header("X-Farm-Id", farm)
                        .contentType("application/json").content("{\"expectedVersion\":2,\"reason\":\"Vẫn lỗi\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.resolvedAt").isEmpty())
                .andExpect(jsonPath("$.data.autoCloseAt").isEmpty());
        transition(ticket, "RESOLVED", 3).andExpect(status().isOk());
        assertThat(detail().path("resolvedAt").isNull()).isFalse();
        transition(ticket, "IN_PROGRESS", 4).andExpect(status().isOk()).andExpect(jsonPath("$.data.resolvedAt").isEmpty());
        transition(ticket, "RESOLVED", 5).andExpect(status().isOk());
        transition(ticket, "CLOSED", 6).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closeReason").value("ADMIN"))
                .andExpect(jsonPath("$.data.resolvedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.rating").isEmpty());
    }

    @Test void autoCloseClosesOnlyDueTicketsOnceWithSystemAuditAndNotification() throws Exception {
        UUID fresh = UUID.randomUUID();
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'Fresh','Help','OTHER','NORMAL')",
                fresh, farm, creator.getId());
        resolve(ticket);
        resolve(fresh);
        jdbc.update("UPDATE support_tickets SET resolved_at=now()-interval '73 hours' WHERE id=?", ticket);

        workflow.autoCloseBatch(100);

        assertThat(jdbc.queryForMap("SELECT status,close_reason,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("status", "CLOSED").containsEntry("close_reason", "AUTO").containsEntry("version", 3L);
        assertThat(jdbc.queryForObject("SELECT resolved_at IS NOT NULL FROM support_tickets WHERE id=?", Boolean.class, ticket)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM support_tickets WHERE id=?", String.class, fresh)).isEqualTo("RESOLVED");
        assertThat(jdbc.queryForMap("SELECT actor_id,from_version,to_version FROM support_ticket_audit_logs WHERE ticket_id=? AND action='AUTO_CLOSE'", ticket))
                .containsEntry("actor_id", null).containsEntry("from_version", 2L).containsEntry("to_version", 3L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notifications WHERE recipient_user_id=? AND related_resource_id=?
                    AND event_code='SUPPORT_AUTO_CLOSED' AND source_event_id IS NOT NULL
                """, Long.class, creator.getId(), ticket)).isEqualTo(1);

        workflow.autoCloseBatch(100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND action='AUTO_CLOSE'", Long.class, ticket))
                .isEqualTo(1);
        // The member can no longer decide on an auto-closed ticket.
        accept(Map.of("expectedVersion", 3, "rating", 5)).andExpect(status().isConflict());
    }

    @Test void activeLimitBlocksFourthOpenTicketAndClosingFreesASlot() throws Exception {
        create("a").andExpect(status().isCreated());
        create("b").andExpect(status().isCreated());
        create("c").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SUPPORT_TICKET_QUOTA_EXCEEDED"));
        // Replaying an accepted key still returns the original ticket even while over the limit.
        create("a").andExpect(status().isCreated());
        mvc.perform(auth(get("/support-tickets/quota"), creator).header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeCount").value(3)).andExpect(jsonPath("$.data.activeLimit").value(3))
                .andExpect(jsonPath("$.data.createdToday").value(3)).andExpect(jsonPath("$.data.dailyLimit").value(5));
        jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE id=?", ticket);
        create("d").andExpect(status().isCreated());
    }

    @Test void dailyLimitCountsTodayOnlyAndResetsAtLocalMidnight() throws Exception {
        for (String key : new String[] {"1", "2", "3", "4"}) {
            create(key).andExpect(status().isCreated());
            jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE farm_id=? AND created_by=?", farm, creator.getId());
        }
        // 1 fixture + 4 created = 5 today.
        create("5").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SUPPORT_TICKET_QUOTA_EXCEEDED"));
        String body = mvc.perform(auth(get("/support-tickets/quota"), creator).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.createdToday").value(5))
                .andReturn().getResponse().getContentAsString();
        Instant resetsAt = Instant.parse(json.readTree(body).path("data").path("dailyResetsAt").asText());
        assertThat(resetsAt).isAfter(Instant.now()).isBefore(Instant.now().plus(Duration.ofHours(24)).plusSeconds(5));

        jdbc.update("UPDATE support_tickets SET created_at=created_at-interval '2 days' WHERE farm_id=? AND created_by=?", farm, creator.getId());
        create("6").andExpect(status().isCreated());
    }

    @Test void quotaIsPerMemberAndPerFarm() throws Exception {
        create("a").andExpect(status().isCreated());
        create("b").andExpect(status().isCreated());
        create("c").andExpect(status().isConflict());
        User other = actor(false);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, other.getId());
        mvc.perform(auth(post("/support-tickets"), other).header("X-Farm-Id", farm).header("Idempotency-Key", "x")
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "title", "Other", "content", "Help", "category", "OTHER", "priority", "NORMAL"))))
                .andExpect(status().isCreated());
        mvc.perform(get("/support-tickets/quota").header("X-Farm-Id", farm)).andExpect(status().isUnauthorized());
    }
}
