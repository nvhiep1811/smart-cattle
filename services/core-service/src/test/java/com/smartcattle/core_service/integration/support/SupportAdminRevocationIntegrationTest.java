package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reply;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Assign;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.ChangeStatus;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Classification;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.service.SupportConversationAdminService;
import com.smartcattle.core_service.domain.support.service.SupportTicketWorkflowService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** SQL lock contention at the public command seam, no HTTP tokens or provider calls. */
@SpringBootTest(properties = {"spring.flyway.default-schema=support_admin_revocation_verify",
        "spring.jpa.properties.hibernate.default_schema=support_admin_revocation_verify",
        "spring.datasource.hikari.schema=support_admin_revocation_verify"})
class SupportAdminRevocationIntegrationTest {
    enum Channel { TICKET, CONVERSATION, STATUS, ASSIGN, CLASSIFY }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SupportTicketWorkflowService tickets;
    @Autowired SupportConversationAdminService conversations;
    private UUID farm;
    private UUID ticket;
    private UUID conversation;
    private User admin;

    @BeforeEach void setup() {
        String name = "support_revoke_" + UUID.randomUUID();
        admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        farm = UUID.randomUUID(); ticket = UUID.randomUUID(); conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Support revocation test')", farm);
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'Test','Help','OTHER','NORMAL')",
                ticket, farm, admin.getId());
        jdbc.update("INSERT INTO support_conversations(id,farm_id,opened_by) VALUES (?,?,?)", conversation, farm, admin.getId());
    }

    @AfterEach void cleanup() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("support_admin_revocation_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM notifications WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_ticket_messages WHERE ticket_id=?", ticket);
            jdbc.update("DELETE FROM support_messages WHERE conversation_id=?", conversation);
            jdbc.update("DELETE FROM support_tickets WHERE id=?", ticket);
            jdbc.update("DELETE FROM support_conversations WHERE id=?", conversation);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            jdbc.update("DELETE FROM users WHERE id=?", admin.getId());
        });
    }

    @ParameterizedTest @EnumSource(Channel.class)
    void disablingAdminWhileReplyWaitsForParentPreventsAllWrites(Channel channel) throws Exception {
        assertRevocationWins(channel, "UPDATE users SET enabled=false WHERE id=?");
    }

    @ParameterizedTest @EnumSource(Channel.class)
    void removingAdminRoleWhileReplyWaitsForParentPreventsAllWrites(Channel channel) throws Exception {
        assertRevocationWins(channel, "UPDATE users SET platform_role=NULL WHERE id=?");
    }

    private void assertRevocationWins(Channel channel, String revoke) throws Exception {
        long outboxBefore = jdbc.queryForObject("SELECT count(*) FROM email_outbox", Long.class);
        AtomicReference<Future<ErrorCode>> reply = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                lockParent(channel);
                reply.set(executor.submit(() -> {
                    try { authenticated(() -> send(channel)); return null; }
                    catch (AppException denied) { return denied.getErrorCode(); }
                }));
                awaitLock(blocker, reply.get());
                jdbc.update(revoke, admin.getId());
            });
            assertThat(reply.get().get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=?", Long.class, ticket)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox", Long.class)).isEqualTo(outboxBefore);
    }

    @ParameterizedTest @EnumSource(Channel.class)
    void admittedReplyHoldsAccountAuthorityUntilTransactionCommits(Channel channel) throws Exception {
        AtomicReference<Future<?>> disable = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                authenticated(() -> send(channel));
                disable.set(executor.submit(() -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", admin.getId())));
                awaitLock(blocker, disable.get());
            });
            disable.get().get(15, TimeUnit.SECONDS);
        }
        String sql = channel == Channel.CONVERSATION ? "SELECT count(*) FROM support_messages WHERE conversation_id=?"
                : "SELECT version FROM support_tickets WHERE id=?";
        assertThat(jdbc.queryForObject(sql, Long.class, channel == Channel.CONVERSATION ? conversation : ticket)).isEqualTo(1);
    }

    private Object send(Channel channel) {
        return switch (channel) {
            case TICKET -> tickets.replyAdmin(ticket, "reply", new Reply("Test reply"));
            case CONVERSATION -> conversations.send(conversation, "reply", new Content("Test reply"));
            case STATUS -> tickets.changeStatus(ticket, new ChangeStatus(Status.IN_PROGRESS, 0L));
            case ASSIGN -> tickets.assign(ticket, new Assign(admin.getId(), 0L));
            case CLASSIFY -> tickets.classify(ticket, new Classification(Category.TECHNICAL, Priority.HIGH, 0L));
        };
    }

    private void lockParent(Channel channel) {
        String table = channel == Channel.CONVERSATION ? "support_conversations" : "support_tickets";
        jdbc.queryForObject("SELECT id FROM " + table + " WHERE id=? FOR UPDATE", UUID.class,
                channel == Channel.CONVERSATION ? conversation : ticket);
    }

    private void awaitLock(int blocker, Future<?> work) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline && !work.isDone()) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker))) return;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        }
        throw new AssertionError("Command must actually wait on the test transaction's PostgreSQL lock");
    }

    private <T> T authenticated(Callable<T> action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(admin, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
        try { return action.call(); }
        catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new IllegalStateException(failure); }
        finally { SecurityContextHolder.clearContext(); }
    }
}
