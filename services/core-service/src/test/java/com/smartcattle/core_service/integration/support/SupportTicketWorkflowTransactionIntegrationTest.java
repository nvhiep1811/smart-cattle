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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
class SupportTicketWorkflowTransactionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired SupportTicketWorkflowService service;
    private UUID farm;
    private UUID ticket;
    private User admin;
    private String token;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        String name = "workflow_tx_" + UUID.randomUUID();
        admin = users.saveAndFlush(User.builder().username(name).email(name+"@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        token = "Bearer " + tokens.generateToken(admin);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Workflow transaction");
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'Test','Help','OTHER','NORMAL')",
                ticket, farm, admin.getId());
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

    private MvcResult reply() throws Exception {
        return mvc.perform(post("/admin/support-tickets/{id}/messages", ticket).header("Authorization", token)
                .header("Idempotency-Key", "retry").contentType("application/json").content("{\"content\":\"Message\"}")
                .with(r -> { r.setRemoteAddr("workflow_tx_"+farm); return r; })).andReturn();
    }

    private MvcResult transition(String status) throws Exception {
        return mvc.perform(patch("/admin/support-tickets/{id}/status", ticket).header("Authorization", token)
                .contentType("application/json").content("{\"status\":\""+status+"\",\"expectedVersion\":0}")
                .with(r -> { r.setRemoteAddr("workflow_tx_"+farm); return r; })).andReturn();
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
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

    @Test void concurrentRetryCreatesExactlyOneMessageAndAudit() throws Exception {
        List<MvcResult> results = race(this::reply, this::reply);
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactly(201, 201);
        assertThat(json.readTree(results.get(0).getResponse().getContentAsString()).path("data"))
                .isEqualTo(json.readTree(results.get(1).getResponse().getContentAsString()).path("data"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void staleConcurrentStatusUpdateDoesNotCreateSecondAudit() throws Exception {
        List<MvcResult> results = race(() -> transition("IN_PROGRESS"), () -> transition("IN_PROGRESS"));
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void closeAndReplyCannotBothSucceedAtTheSameVersion() throws Exception {
        jdbc.update("UPDATE support_tickets SET status='RESOLVED' WHERE id=?", ticket);
        List<MvcResult> results = race(this::reply, () -> transition("CLOSED"));
        List<Integer> codes = results.stream().map(r -> r.getResponse().getStatus()).toList();
        assertThat(codes.equals(List.of(201,409)) || codes.equals(List.of(409,200))).isTrue();
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket))
                .isEqualTo(codes.getFirst()==201 ? 1L : 0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void realAuditConstraintFailureRollsBackReplyAndVersion() throws Exception {
        // Deliberately seed a conflicting next-version audit in this isolated fixture.
        jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,?,'CHANGE_STATUS',0,1)",
                UUID.randomUUID(), ticket, farm, admin.getId());
        assertThat(reply().getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void creatorReplyAndAdminCloseUseTheRealMemberLockPath() throws Exception {
        String name = "member_race_" + UUID.randomUUID();
        User member = users.saveAndFlush(User.builder().username(name).email(name+"@example.test")
                .password("unused-test-hash").build());
        try {
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                    UUID.randomUUID(), farm, member.getId());
            jdbc.update("UPDATE support_tickets SET status='RESOLVED',created_by=? WHERE id=?", member.getId(), ticket);
            String memberToken = "Bearer " + tokens.generateToken(member);
            List<MvcResult> results = race(() -> mvc.perform(post("/support-tickets/{id}/messages", ticket)
                    .header("Authorization", memberToken).header("X-Farm-Id", farm).header("Idempotency-Key", "member-race")
                    .contentType("application/json").content("{\"content\":\"More information\"}")
                    .with(r -> { r.setRemoteAddr("member_race_"+farm); return r; })).andReturn(), () -> transition("CLOSED"));
            List<Integer> codes = results.stream().map(r -> r.getResponse().getStatus()).toList();
            assertThat(codes.equals(List.of(201,409)) || codes.equals(List.of(409,200))).isTrue();
            assertThat(jdbc.queryForMap("SELECT status,version FROM support_tickets WHERE id=?", ticket))
                    .containsEntry("version", 1L).containsEntry("status", codes.getFirst()==201 ? "RESOLVED" : "CLOSED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=? AND sender_user_id=?",
                    Long.class, ticket, member.getId())).isEqualTo(codes.getFirst()==201 ? 1L : 0L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM notifications WHERE farm_id=? AND related_resource_id=?", farm, ticket);
            jdbc.update("DELETE FROM notification_deliveries WHERE event_id IN (SELECT id FROM notification_events WHERE farm_id=? AND related_resource_id=?)", farm, ticket);
            jdbc.update("DELETE FROM notification_events WHERE farm_id=? AND related_resource_id=?", farm, ticket);
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_ticket_messages WHERE ticket_id=?", ticket);
            jdbc.update("UPDATE support_tickets SET created_by=? WHERE id=?", admin.getId(), ticket);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=? AND user_id=?", farm, member.getId());
            users.deleteById(member.getId());
        }
    }

    private MvcResult assignTo(UUID assignee, long version) throws Exception {
        return mvc.perform(patch("/admin/support-tickets/{id}/assignment", ticket).header("Authorization", token)
                .contentType("application/json").content("{\"assignedAdminId\":\""+assignee+"\",\"expectedVersion\":"+version+"}")
                .with(r -> { r.setRemoteAddr("assignment_race_"+farm); return r; })).andReturn();
    }

    @Test void concurrentAndStaleAssignmentCannotOverwriteWinner() throws Exception {
        String name = "assignee_race_" + UUID.randomUUID();
        User other = users.saveAndFlush(User.builder().username(name).email(name+"@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        try {
            List<MvcResult> results = race(() -> assignTo(admin.getId(), 0), () -> assignTo(other.getId(), 0));
            assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactlyInAnyOrder(200,409);
            UUID winner = results.getFirst().getResponse().getStatus()==200 ? admin.getId() : other.getId();
            assertThat(assignTo(winner.equals(admin.getId()) ? other.getId() : admin.getId(), 0).getResponse().getStatus()).isEqualTo(409);
            assertThat(jdbc.queryForMap("SELECT assigned_admin_id,version FROM support_tickets WHERE id=?", ticket))
                    .containsEntry("assigned_admin_id", winner).containsEntry("version", 1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND action='ASSIGN'", Long.class, ticket)).isEqualTo(1);
        } finally {
            jdbc.update("UPDATE support_tickets SET assigned_admin_id=NULL WHERE id=?", ticket);
            users.deleteById(other.getId());
        }
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void directServiceCallsCannotBypassAdminBoundary() {
        assertThatThrownBy(() -> service.replyAdmin(ticket, "key", null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.messagesAdmin(ticket, 0, 20)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.assign(ticket, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.changeStatus(ticket, null)).isInstanceOf(AccessDeniedException.class);
    }
}
