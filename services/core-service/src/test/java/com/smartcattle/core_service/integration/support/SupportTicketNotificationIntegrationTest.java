package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.service.SupportTicketNotificationPublisher;
import com.smartcattle.core_service.domain.support.service.SupportTicketNotificationPublisher.Event;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real transactions; every fixture and concurrent executor is local to one test. */
@SpringBootTest(properties = "app.email.public-web-origin=https://smartcattle.test")
@AutoConfigureMockMvc
class SupportTicketNotificationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @MockitoSpyBean SupportTicketNotificationPublisher notifications;
    private User admin;
    private User creator;
    private User owner;
    private UUID farm;
    private UUID ticket;
    private UUID membership;
    private String adminToken;
    private String creatorToken;

    private User user(String suffix, boolean platformAdmin) {
        String name = "ticket_notify_" + suffix + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(platformAdmin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    @BeforeEach void setup() {
        admin = user("admin", true);
        creator = user("creator", false);
        owner = user("owner", false);
        adminToken = "Bearer " + tokens.generateToken(admin);
        creatorToken = "Bearer " + tokens.generateToken(creator);
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Ticket notification fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", membership, farm, creator.getId());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner.getId());
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority)
                VALUES (?,?,?,'Private title','Private body','OTHER','NORMAL')
                """, ticket, farm, creator.getId());
    }

    @AfterEach void cleanup() {
        SupportTicketNotificationPublisher target = AopTestUtils.getUltimateTargetObject(notifications);
        reset(target);
        if (farm != null) jdbc.update("DELETE FROM notifications WHERE farm_id=?", farm);
        if (farm != null) jdbc.update("DELETE FROM notification_deliveries WHERE farm_id=?", farm);
        if (farm != null) jdbc.update("DELETE FROM notification_events WHERE farm_id=?", farm);
        if (ticket != null) {
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "support-ticket:" + ticket + ":%");
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_ticket_messages WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_tickets WHERE id=?", ticket);
        }
        if (membership != null) jdbc.update("DELETE FROM notification_preferences WHERE farm_membership_id=?", membership);
        if (farm != null) {
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (admin != null) users.deleteById(admin.getId());
        if (creator != null) users.deleteById(creator.getId());
        if (owner != null) users.deleteById(owner.getId());
    }

    private MvcResult reply(String key) throws Exception {
        return mvc.perform(post("/admin/support-tickets/{id}/messages", ticket)
                .header("Authorization", adminToken).header("Idempotency-Key", key)
                .contentType("application/json").content("{\"content\":\"Private admin response\"}")
                .with(r -> { r.setRemoteAddr("ticket_notify_" + farm); return r; })).andReturn();
    }

    private MvcResult transition(String state, long version) throws Exception {
        return mvc.perform(patch("/admin/support-tickets/{id}/status", ticket).header("Authorization", adminToken)
                .contentType("application/json").content("{\"status\":\"" + state + "\",\"expectedVersion\":" + version + "}")
                .with(r -> { r.setRemoteAddr("ticket_notify_" + farm); return r; })).andReturn();
    }

    private long count() {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE related_resource_id=?", Long.class, ticket);
    }

    @Test void pushOnlySupportReplyKeepsAnEventWithoutInboxOrUnconsentedEmail() throws Exception {
        preferences("SYSTEM", "PUSH");
        assertThat(reply("push-only").getResponse().getStatus()).isEqualTo(201);
        assertThat(reply("push-only").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + ticket + ":update:%")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=?",
                Long.class, farm, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, farm)).containsExactly("PUSH");
    }

    @Test void emailOptInWithoutActualMailboxProofIsATerminalSkipNotAnUnboundEmail() throws Exception {
        preferences("SYSTEM", "EMAIL");
        assertThat(reply("email-no-proof").getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + ticket + ":update:%")).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'",
                String.class, farm)).isEqualTo("SKIPPED_NO_VERIFIED_EMAIL");
    }

    @Test void actualProofAndEmailOptInQueueOneBoundIntentRatherThanSendInline() throws Exception {
        preferences("SYSTEM", "EMAIL");
        jdbc.update("UPDATE users SET email_verified=true WHERE id=?", creator.getId());
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'WORKER_EMAIL')",
                creator.getId(), creator.getEmail().toLowerCase(Locale.ROOT));
        assertThat(reply("email-proof").getResponse().getStatus()).isEqualTo(201);
        assertThat(reply("email-proof").getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT state FROM notification_deliveries WHERE farm_id=? AND channel='EMAIL'",
                String.class, farm)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + ticket + ":update:%")).isZero();
    }

    private void preferences(String types, String channels) {
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,
                    quiet_hours_start,quiet_hours_end,time_zone)
                VALUES (?,?,string_to_array(?,','),string_to_array(?,','),true,'00:00','23:59','Asia/Ho_Chi_Minh')
                ON CONFLICT(farm_membership_id) DO UPDATE SET enabled_types=EXCLUDED.enabled_types,channels=EXCLUDED.channels
                """, UUID.randomUUID(), membership, types, channels);
    }

    @Test void adminReplyNotifiesOnlyCreatorWithSafeContentAndScopedInbox() throws Exception {
        assertThat(reply("first").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(1);
        var row = jdbc.queryForMap("SELECT * FROM notifications WHERE related_resource_id=?", ticket);
        assertThat(row).containsEntry("recipient_user_id", creator.getId()).containsEntry("farm_id", farm)
                .containsEntry("type", "SYSTEM").containsEntry("related_resource_type", "SUPPORT_TICKET")
                .containsEntry("priority", "NORMAL").containsEntry("read_at", null);
        assertThat(row.get("content").toString()).doesNotContain("Private body", "Private title", "Private admin response");
        String notification = row.get("id").toString();
        mvc.perform(get("/notifications").header("Authorization", creatorToken).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].relatedResourceId").value(ticket.toString()));
        mvc.perform(get("/notifications").header("Authorization", creatorToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        String ownerToken = "Bearer " + tokens.generateToken(owner);
        mvc.perform(get("/notifications").header("Authorization", ownerToken).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        mvc.perform(patch("/notifications/{id}/read", notification).header("Authorization", ownerToken).header("X-Farm-Id", farm))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/notifications/{id}/read", notification).header("Authorization", creatorToken).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.readAt").isNotEmpty());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
        mvc.perform(get("/notifications").header("Authorization", creatorToken).header("X-Farm-Id", farm))
                .andExpect(status().isForbidden());
    }

    @Test void statusEventsNotifyOnceAndClosedReplyReplayDoesNotNotifyAgain() throws Exception {
        assertThat(reply("original").getResponse().getStatus()).isEqualTo(201);
        assertThat(transition("IN_PROGRESS", 1).getResponse().getStatus()).isEqualTo(200);
        assertThat(transition("IN_PROGRESS", 1).getResponse().getStatus()).isEqualTo(409);
        assertThat(transition("RESOLVED", 2).getResponse().getStatus()).isEqualTo(200);
        assertThat(transition("CLOSED", 3).getResponse().getStatus()).isEqualTo(200);
        assertThat(count()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + ticket + ":update:%")).isZero();
        assertThat(reply("original").getResponse().getStatus()).isEqualTo(201);
        assertThat(reply("new").getResponse().getStatus()).isEqualTo(409);
        assertThat(count()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + ticket + ":update:%")).isZero();
    }

    @Test void memberReplyAssignmentAndClassificationDoNotNotify() throws Exception {
        mvc.perform(post("/support-tickets/{id}/messages", ticket).header("Authorization", creatorToken)
                        .header("X-Farm-Id", farm).header("Idempotency-Key", "member")
                        .contentType("application/json").content("{\"content\":\"More information\"}"))
                .andExpect(status().isCreated());
        mvc.perform(patch("/admin/support-tickets/{id}/assignment", ticket).header("Authorization", adminToken)
                        .contentType("application/json").content("{\"assignedAdminId\":\""+admin.getId()+"\",\"expectedVersion\":1}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/admin/support-tickets/{id}/classification", ticket).header("Authorization", adminToken)
                        .contentType("application/json").content("{\"category\":\"BILLING\",\"priority\":\"HIGH\",\"expectedVersion\":2}"))
                .andExpect(status().isOk());
        assertThat(count()).isZero();
    }

    @Test void preferencesGateSystemAndInAppButQuietHoursDoNotHidePassiveInbox() throws Exception {
        preferences("WORK", "IN_APP");
        assertThat(reply("off-type").getResponse().getStatus()).isEqualTo(201);
        preferences("SYSTEM", "EMAIL");
        assertThat(reply("off-channel").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isZero();
        preferences("SYSTEM", "IN_APP");
        assertThat(reply("enabled").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(1);
        // Enabling preferences later must not re-deliver a previously skipped event on retry.
        assertThat(reply("off-type").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(1);
    }

    @Test void inactiveFarmMembershipOrUserSuppressNotificationNotAdminReply() throws Exception {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        assertThat(reply("farm-off").getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", farm);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
        assertThat(reply("membership-off").getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", membership);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", creator.getId());
        assertThat(reply("user-off").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isZero();
        jdbc.update("UPDATE users SET enabled=true WHERE id=?", creator.getId());
        assertThat(reply("active").getResponse().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(1);
    }

    @Test void concurrentReplayCreatesOneReplyAuditAndNotification() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return reply("race"); });
            var second = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return reply("race"); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
            assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactly(201,201);
            assertThat(json.readTree(results.getFirst().getResponse().getContentAsString()).path("data"))
                    .isEqualTo(json.readTree(results.getLast().getResponse().getContentAsString()).path("data"));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isEqualTo(1);
    }

    @Test void auditFailureRollsBackMessageVersionAndLeavesNoNotification() throws Exception {
        jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,?,'CHANGE_STATUS',0,1)",
                UUID.randomUUID(), ticket, farm, admin.getId());
        assertThat(reply("rollback").getResponse().getStatus()).isEqualTo(409);
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isZero();
    }

    @Test void failureAfterNotificationInsertRollsBackWholeReplyTransaction() throws Exception {
        SupportTicketNotificationPublisher target = AopTestUtils.getUltimateTargetObject(notifications);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            assertThat(count()).isEqualTo(1);
            throw new DataIntegrityViolationException("Injected failure after real inbox insertion");
        }).when(target).changed(ticket, admin.getId(), Event.REPLY);
        assertThat(reply("failure").getResponse().getStatus()).isEqualTo(409);
        assertThat(count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isZero();
    }
}
