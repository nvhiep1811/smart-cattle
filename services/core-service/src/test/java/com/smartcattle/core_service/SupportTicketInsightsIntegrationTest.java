package com.smartcattle.core_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.List;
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

/**
 * Data the Super Admin desk needs, derived from existing tables (no migration): sender name and role,
 * rating in lists, accepted/reopen times from the audit log, message kind, an attachment placeholder,
 * server-side filters, closed-ticket stats and a per-ticket event list.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SupportTicketInsightsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    private UUID farm;
    private UUID ticket;
    private User creator;
    private User admin;
    private final String ip = "test_support_insights_" + UUID.randomUUID();

    private User actor(boolean isAdmin, String displayName) {
        String name = "insights_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").displayName(displayName)
                .password("unused-test-hash").platformRole(isAdmin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        creator = actor(false, "Nguyễn Minh An");
        admin = actor(true, null);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Trại Insights " + farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, creator.getId());
        insertTicket(ticket, "Không đồng bộ được cân nặng");
    }

    private void insertTicket(UUID id, String title) {
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,?,'Help','OTHER','NORMAL')",
                id, farm, creator.getId(), title);
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
        return request.header("Authorization", "Bearer " + tokens.generateToken(user))
                .with(r -> { r.setRemoteAddr(ip); return r; });
    }

    private MockHttpServletRequestBuilder member(MockHttpServletRequestBuilder request) {
        return auth(request, creator).header("X-Farm-Id", farm);
    }

    private long version(UUID id) {
        return jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, id);
    }

    private ResultActions transition(UUID id, String target) throws Exception {
        return mvc.perform(auth(patch("/admin/support-tickets/{id}/status", id), admin).contentType("application/json")
                .content(json.writeValueAsString(Map.of("status", target, "expectedVersion", version(id)))));
    }

    private void resolve(UUID id) throws Exception {
        if (jdbc.queryForObject("SELECT status FROM support_tickets WHERE id=?", String.class, id).equals("OPEN")) {
            transition(id, "IN_PROGRESS").andExpect(status().isOk());
        }
        transition(id, "RESOLVED").andExpect(status().isOk());
    }

    private void memberReopen(UUID id, String reason) throws Exception {
        mvc.perform(member(post("/support-tickets/{id}/reopen", id)).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("expectedVersion", version(id), "reason", reason))))
                .andExpect(status().isOk());
    }

    private void memberAccept(UUID id, int rating) throws Exception {
        mvc.perform(member(post("/support-tickets/{id}/accept", id)).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("expectedVersion", version(id), "rating", rating))))
                .andExpect(status().isOk());
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }

    /** Admin list for this farm; `params` are name/value pairs. */
    private JsonNode adminList(String... params) throws Exception {
        MockHttpServletRequestBuilder request = auth(get("/admin/support-tickets"), admin).param("farmId", farm.toString());
        for (int i = 0; i < params.length; i += 2) request = request.param(params[i], params[i + 1]);
        return data(mvc.perform(request).andExpect(status().isOk())).path("items");
    }

    @Test void ticketsCarryCreatorNameAndFarmRole() throws Exception {
        mvc.perform(member(get("/support-tickets/{id}", ticket)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdByName").value("Nguyễn Minh An"))
                .andExpect(jsonPath("$.data.createdByRole").value("FIELD_WORKER"));
        JsonNode item = adminList().get(0);
        assertThat(item.path("createdByName").asText()).isEqualTo("Nguyễn Minh An");
        assertThat(item.path("createdByRole").asText()).isEqualTo("FIELD_WORKER");

        // No display name: fall back to the username.
        jdbc.update("UPDATE users SET display_name=NULL WHERE id=?", creator.getId());
        mvc.perform(auth(get("/admin/support-tickets/{id}", ticket), admin))
                .andExpect(jsonPath("$.data.createdByName").value(creator.getUsername()));
    }

    @Test void listsCarryRatingAcceptedAtAndMemberReopens() throws Exception {
        assertThat(adminList().get(0).path("acceptedAt").isNull()).isTrue();
        resolve(ticket);
        memberReopen(ticket, "Vẫn còn lỗi");
        // An admin reopening a resolved ticket is not a customer reopen.
        resolve(ticket);
        transition(ticket, "IN_PROGRESS").andExpect(status().isOk());
        resolve(ticket);
        memberAccept(ticket, 4);

        JsonNode item = adminList().get(0);
        assertThat(item.path("rating").asInt()).isEqualTo(4);
        assertThat(item.path("acceptedAt").isNull()).isFalse();
        assertThat(item.path("reopenCount").asInt()).isEqualTo(1);
        assertThat(item.path("lastReopenedAt").isNull()).isFalse();
        mvc.perform(member(get("/support-tickets/{id}", ticket)))
                .andExpect(jsonPath("$.data.reopenCount").value(1))
                .andExpect(jsonPath("$.data.rating").value(4));
    }

    @Test void messagesExposeKindAndAnEmptyAttachmentList() throws Exception {
        mvc.perform(auth(post("/admin/support-tickets/{id}/messages", ticket), admin).header("Idempotency-Key", "a1")
                        .contentType("application/json").content("{\"content\":\"Anh thử lại giúp em\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.kind").value("REPLY"))
                .andExpect(jsonPath("$.data.attachments").isArray())
                .andExpect(jsonPath("$.data.attachments").isEmpty());
        resolve(ticket);
        memberReopen(ticket, "Vẫn còn lỗi");
        JsonNode messages = data(mvc.perform(member(get("/support-tickets/{id}/messages", ticket)))
                .andExpect(status().isOk())).path("items");
        assertThat(messages.get(0).path("kind").asText()).isEqualTo("REPLY");
        assertThat(messages.get(1).path("kind").asText()).isEqualTo("REOPEN_REASON");
        assertThat(messages.get(1).path("content").asText()).isEqualTo("Vẫn còn lỗi");
    }

    @Test void repliesRejectAttachmentsAndTheReservedReopenKey() throws Exception {
        mvc.perform(member(post("/support-tickets/{id}/messages", ticket)).header("Idempotency-Key", "reopen:fake")
                        .contentType("application/json").content("{\"content\":\"Giả làm lý do mở lại\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(member(post("/support-tickets/{id}/messages", ticket)).header("Idempotency-Key", "k1")
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "Kèm ảnh", "attachmentIds", List.of("x")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ATTACHMENTS_NOT_SUPPORTED"));
        mvc.perform(member(post("/support-tickets/{id}/messages", ticket)).header("Idempotency-Key", "k2")
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "Không kèm gì", "attachmentIds", List.of()))))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket))
                .isEqualTo(1);
    }

    @Test void adminListFiltersByCloseReasonClosedTimeAndSearch() throws Exception {
        UUID other = UUID.randomUUID();
        insertTicket(other, "Hỏi cách xuất Excel");
        resolve(ticket);
        memberAccept(ticket, 5);
        resolve(other);
        transition(other, "CLOSED").andExpect(status().isOk());

        assertThat(adminList("closeReason", "MEMBER_ACCEPTED")).hasSize(1);
        assertThat(adminList("closeReason", "ADMIN").get(0).path("id").asText()).isEqualTo(other.toString());
        assertThat(adminList("closedFrom", "2000-01-01T00:00:00Z", "closedTo", "2000-01-02T00:00:00Z")).isEmpty();
        assertThat(adminList("closedFrom", "2000-01-01T00:00:00Z")).hasSize(2);
        assertThat(adminList("q", "xuất excel").get(0).path("id").asText()).isEqualTo(other.toString());
        String code = ticket.toString().replace("-", "").substring(0, 6).toUpperCase();
        assertThat(adminList("q", "#" + code).get(0).path("id").asText()).isEqualTo(ticket.toString());
        assertThat(adminList("q", "Insights")).hasSize(2);
        // LIKE wildcards in the search are literal.
        assertThat(adminList("q", "%")).isEmpty();
        JsonNode page = data(mvc.perform(auth(get("/admin/support-tickets"), admin)
                .param("farmId", farm.toString()).param("closeReason", "ADMIN")));
        assertThat(page.path("page").path("totalElements").asLong()).isEqualTo(1);
    }

    @Test void statsSummariseClosedTicketsForSuperAdminOnly() throws Exception {
        UUID other = UUID.randomUUID();
        insertTicket(other, "Hỏi cách xuất Excel");
        resolve(ticket);
        memberAccept(ticket, 4);
        resolve(other);
        transition(other, "CLOSED").andExpect(status().isOk());
        jdbc.update("UPDATE support_tickets SET created_at=closed_at - interval '90 minutes' WHERE id IN (?,?)", ticket, other);

        mvc.perform(auth(get("/admin/support-tickets/stats?farmId=" + farm), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closedCount").value(2))
                .andExpect(jsonPath("$.data.avgRating").value(4.0))
                .andExpect(jsonPath("$.data.avgHandleMinutes").value(90))
                .andExpect(jsonPath("$.data.byCloseReason.MEMBER_ACCEPTED").value(1))
                .andExpect(jsonPath("$.data.byCloseReason.ADMIN").value(1))
                .andExpect(jsonPath("$.data.byCloseReason.AUTO").value(0));
        mvc.perform(auth(get("/admin/support-tickets/stats?farmId=" + farm
                        + "&closedFrom=2000-01-01T00:00:00Z&closedTo=2000-01-02T00:00:00Z"), admin))
                .andExpect(jsonPath("$.data.closedCount").value(0))
                .andExpect(jsonPath("$.data.avgRating").isEmpty());
        mvc.perform(member(get("/admin/support-tickets/stats"))).andExpect(status().isForbidden());
    }

    @Test void eventsListTheLifecycleWithTheReopenReason() throws Exception {
        resolve(ticket);
        memberReopen(ticket, "Vẫn còn lỗi");
        resolve(ticket);
        memberAccept(ticket, 5);

        JsonNode events = data(mvc.perform(auth(get("/admin/support-tickets/{id}/events", ticket), admin))
                .andExpect(status().isOk()));
        assertThat(events).extracting(e -> e.path("type").asText())
                .containsExactly("ACCEPTED", "RESOLVED", "REOPENED", "RESOLVED", "CLOSED");
        JsonNode reopened = events.get(2);
        assertThat(reopened.path("reason").asText()).isEqualTo("Vẫn còn lỗi");
        assertThat(reopened.path("actorRole").asText()).isEqualTo("MEMBER");
        assertThat(events.get(0).path("actorRole").asText()).isEqualTo("ADMIN");
        assertThat(events.get(4).path("closeReason").asText()).isEqualTo("MEMBER_ACCEPTED");

        mvc.perform(auth(get("/admin/support-tickets/{id}/events", UUID.randomUUID()), admin)).andExpect(status().isNotFound());
        mvc.perform(member(get("/admin/support-tickets/{id}/events", ticket))).andExpect(status().isForbidden());
    }

    @Test void autoCloseShowsAsASystemEvent() throws Exception {
        resolve(ticket);
        jdbc.update("UPDATE support_tickets SET resolved_at=CURRENT_TIMESTAMP - interval '100 hours' WHERE id=?", ticket);
        jdbc.update("""
                UPDATE support_tickets SET status='CLOSED',closed_at=CURRENT_TIMESTAMP,close_reason='AUTO',version=version+1 WHERE id=?
                """, ticket);
        jdbc.update("""
                INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version,detail)
                VALUES (?,?,?,NULL,'AUTO_CLOSE',?,?,jsonb_build_object('fromStatus','RESOLVED','toStatus','CLOSED'))
                """, UUID.randomUUID(), ticket, farm, version(ticket) - 1, version(ticket));
        JsonNode events = data(mvc.perform(auth(get("/admin/support-tickets/{id}/events", ticket), admin)));
        JsonNode last = events.get(events.size() - 1);
        assertThat(last.path("type").asText()).isEqualTo("AUTO_CLOSED");
        assertThat(last.path("actorRole").asText()).isEqualTo("SYSTEM");
        assertThat(last.path("actorId").isNull()).isTrue();
    }

    @Test void conversationsCarryOpenerNameAndRole() throws Exception {
        mvc.perform(member(post("/support-conversations")).header("Idempotency-Key", "c1")
                        .contentType("application/json").content("{\"content\":\"Cho em hỏi về gói\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.openedByName").value("Nguyễn Minh An"))
                .andExpect(jsonPath("$.data.openedByRole").value("FIELD_WORKER"));
        JsonNode items = data(mvc.perform(auth(get("/admin/support-conversations?farmId=" + farm), admin))
                .andExpect(status().isOk())).path("items");
        assertThat(items.get(0).path("openedByName").asText()).isEqualTo("Nguyễn Minh An");
    }
}
