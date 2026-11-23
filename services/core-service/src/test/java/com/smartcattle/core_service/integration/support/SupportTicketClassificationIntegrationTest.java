package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** No outer transaction: exercises real commits, contention and rollback. */
@SpringBootTest
@AutoConfigureMockMvc
class SupportTicketClassificationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired SupportTicketWorkflowService service;
    private User admin;
    private UUID farm;
    private UUID ticket;
    private String token;

    @BeforeEach void setup() {
        String name = "classification_" + UUID.randomUUID();
        admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        token = "Bearer " + tokens.generateToken(admin);
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Classification fixture");
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority,assigned_admin_id)
                VALUES (?,?,?,'Private title','Private content','OTHER','NORMAL',?)
                """, ticket, farm, admin.getId(), admin.getId());
    }

    @AfterEach void cleanup() {
        if (ticket != null) {
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_ticket_messages WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_tickets WHERE id=?", ticket);
        }
        if (farm != null) jdbc.update("DELETE FROM farms WHERE id=?", farm);
        if (admin != null) users.deleteById(admin.getId());
    }

    private MvcResult update(String category, String priority, long version) throws Exception {
        return request(ticket, token, "{\"category\":\"" + category + "\",\"priority\":\"" + priority
                + "\",\"expectedVersion\":" + version + "}");
    }

    private MvcResult request(UUID id, String auth, String body) throws Exception {
        return mvc.perform(patch("/admin/support-tickets/{id}/classification", id)
                .header("Authorization", auth).header("X-Farm-Id", farm)
                .contentType("application/json").content(body)
                .with(r -> { r.setRemoteAddr("classification_" + farm); return r; })).andReturn();
    }

    @Test void updatesClassificationOnlyAndExposesSafeAuditMetadata() throws Exception {
        var result = update("BILLING", "HIGH", 0);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        var data = json.readTree(result.getResponse().getContentAsString()).path("data");
        assertThat(data.path("category").asText()).isEqualTo("BILLING");
        assertThat(data.path("priority").asText()).isEqualTo("HIGH");
        assertThat(data.path("version").asLong()).isEqualTo(1);
        assertThat(data.path("status").asText()).isEqualTo("OPEN");
        assertThat(data.path("assignedAdminId").asText()).isEqualTo(admin.getId().toString());
        assertThat(data.path("content").asText()).isEqualTo("Private content");
        assertThat(jdbc.queryForMap("""
                SELECT action,from_version,to_version,detail->>'fromCategory' AS old_category,
                    detail->>'toCategory' AS new_category,detail->>'fromPriority' AS old_priority,
                    detail->>'toPriority' AS new_priority FROM support_ticket_audit_logs WHERE ticket_id=?
                """, ticket)).containsEntry("action", "UPDATE_CLASSIFICATION")
                .containsEntry("from_version", 0L).containsEntry("to_version", 1L)
                .containsEntry("old_category", "OTHER").containsEntry("new_category", "BILLING")
                .containsEntry("old_priority", "NORMAL").containsEntry("new_priority", "HIGH");
        mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET")
                        .param("targetId", ticket.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[0].action").value("UPDATE_CLASSIFICATION"));
    }

    @Test void staleSameValueAndClosedRequestsDoNotWrite() throws Exception {
        assertThat(update("OTHER", "NORMAL", 0).getResponse().getStatus()).isEqualTo(409);
        assertThat(update("BILLING", "HIGH", 1).getResponse().getStatus()).isEqualTo(409);
        jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE id=?", ticket);
        assertThat(update("BILLING", "HIGH", 0).getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isZero();
    }

    @Test void rejectsInvalidInputAndMissingTicket() throws Exception {
        for (String body : new String[]{"{}", "{\"category\":\"UNKNOWN\",\"priority\":\"HIGH\",\"expectedVersion\":0}",
                "{\"category\":\"BILLING\",\"priority\":\"URGENT\",\"expectedVersion\":0}",
                "{\"category\":\"BILLING\",\"priority\":\"HIGH\",\"expectedVersion\":-1}",
                "{\"category\":\"BILLING\",\"priority\":\"HIGH\"}"}) {
            assertThat(request(ticket, token, body).getResponse().getStatus()).isEqualTo(400);
        }
        assertThat(request(UUID.randomUUID(), token,
                "{\"category\":\"BILLING\",\"priority\":\"HIGH\",\"expectedVersion\":0}")
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test void creatorRolesCannotClassifyAndRevokedAdminCannotUseOldToken() throws Exception {
        String body = "{\"category\":\"BILLING\",\"priority\":\"HIGH\",\"expectedVersion\":0}";
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            String name = "classification_member_" + UUID.randomUUID();
            User member = users.saveAndFlush(User.builder().username(name).email(name+"@example.test")
                    .password("unused-test-hash").build());
            try {
                jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                        UUID.randomUUID(), farm, member.getId(), role);
                jdbc.update("UPDATE support_tickets SET created_by=? WHERE id=?", member.getId(), ticket);
                assertThat(request(ticket, "Bearer " + tokens.generateToken(member), body).getResponse().getStatus()).isEqualTo(403);
            } finally {
                jdbc.update("UPDATE support_tickets SET created_by=? WHERE id=?", admin.getId(), ticket);
                jdbc.update("DELETE FROM farm_memberships WHERE farm_id=? AND user_id=?", farm, member.getId());
                users.deleteById(member.getId());
            }
        }
        mvc.perform(patch("/admin/support-tickets/{id}/classification", ticket).contentType("application/json")
                .content(body)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        assertThat(request(ticket, token, body).getResponse().getStatus()).isEqualTo(403);
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var one = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return first.call(); });
            var two = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return second.call(); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void concurrentUpdatesHaveOneWinnerAndMatchingAudit() throws Exception {
        var results = race(() -> update("BILLING", "HIGH", 0), () -> update("ACCOUNT", "LOW", 0));
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactlyInAnyOrder(200,409);
        boolean firstWon = results.getFirst().getResponse().getStatus() == 200;
        assertThat(jdbc.queryForMap("SELECT category,priority,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("category", firstWon ? "BILLING" : "ACCOUNT")
                .containsEntry("priority", firstWon ? "HIGH" : "LOW").containsEntry("version", 1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT detail->>'toCategory' FROM support_ticket_audit_logs WHERE ticket_id=?", String.class, ticket))
                .isEqualTo(firstWon ? "BILLING" : "ACCOUNT");
    }

    @Test void classificationAndCloseCannotBothCommitAtSameVersion() throws Exception {
        jdbc.update("UPDATE support_tickets SET status='RESOLVED' WHERE id=?", ticket);
        var results = race(() -> update("BILLING", "HIGH", 0), () -> mvc.perform(
                patch("/admin/support-tickets/{id}/status", ticket).header("Authorization", token)
                        .contentType("application/json").content("{\"status\":\"CLOSED\",\"expectedVersion\":0}")
                        .with(r -> { r.setRemoteAddr("classification_close_"+farm); return r; })).andReturn());
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactlyInAnyOrder(200,409);
        boolean classified = results.getFirst().getResponse().getStatus() == 200;
        assertThat(jdbc.queryForMap("SELECT category,status,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("category", classified ? "BILLING" : "OTHER")
                .containsEntry("status", classified ? "RESOLVED" : "CLOSED").containsEntry("version", 1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void auditFailureRollsBackClassificationAndVersion() throws Exception {
        jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,?,'CHANGE_STATUS',0,1)",
                UUID.randomUUID(), ticket, farm, admin.getId());
        assertThat(update("BILLING", "HIGH", 0).getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForMap("SELECT category,priority,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("category", "OTHER").containsEntry("priority", "NORMAL").containsEntry("version", 0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test
    @WithMockUser(roles = "FIELD_WORKER")
    void directServiceCallCannotBypassAdminAuthorization() {
        assertThatThrownBy(() -> service.classify(ticket, null)).isInstanceOf(AccessDeniedException.class);
    }

    @Test void adminCanChangeOneFieldInResolvedTicketOfSuspendedFarm() throws Exception {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        jdbc.update("UPDATE support_tickets SET status='RESOLVED' WHERE id=?", ticket);
        assertThat(update("BILLING", "NORMAL", 0).getResponse().getStatus()).isEqualTo(200);
        assertThat(update("BILLING", "LOW", 1).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForMap("SELECT category,priority,status,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("category", "BILLING").containsEntry("priority", "LOW")
                .containsEntry("status", "RESOLVED").containsEntry("version", 2L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(2);
    }
}
