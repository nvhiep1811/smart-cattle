package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.domain.support.repository.SupportTicketNotificationRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketNotificationRepository.Event;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.sql.Connection;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Separate real PostgreSQL transactions reproduce the member farm -> ticket / job ticket -> farm cycle. */
class SupportAutoCloseLockOrderIntegrationTest extends AiUsageTestDatabase {
    @Test void memberCanReopenWhileAutoCloseSkipsItsLockedFarm() throws Exception {
        UUID ticket = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority,status,resolved_at,version)
                VALUES (?,?,?,'Lock order','Fixture','OTHER','NORMAL','RESOLVED',CURRENT_TIMESTAMP-INTERVAL '4 days',2)
                """, ticket, farm, worker);
        CompletableFuture<Integer> jobPid = new CompletableFuture<>();
        try (var executor = Executors.newSingleThreadExecutor();
             Connection member = jdbc.getDataSource().getConnection()) {
            member.setAutoCommit(false);
            try (var lock = member.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                lock.setObject(1, farm);
                lock.executeQuery().close();
            }
            var job = executor.submit(() -> {
                try (Connection connection = jdbc.getDataSource().getConnection()) {
                    connection.setAutoCommit(false);
                    var jobJdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    jobPid.complete(jobJdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    try {
                        var due = new SupportTicketWorkflowRepository(jobJdbc).autoCloseDue(Duration.ofHours(72), 100);
                        for (UUID closed : due) new SupportTicketNotificationRepository(jobJdbc).changed(closed, null, Event.AUTO_CLOSED);
                        connection.commit();
                        return due.size();
                    } catch (Exception error) {
                        connection.rollback();
                        throw error;
                    }
                }
            });
            try {
                int pid = jobPid.get(5, TimeUnit.SECONDS);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!job.isDone()) {
                    // A successful SKIP LOCKED job may close its connection between
                    // isDone() and this query; an absent PID is not a test failure.
                    var waits = jdbc.queryForList("SELECT wait_event_type FROM pg_stat_activity WHERE pid=?", String.class, pid);
                    if (waits.contains("Lock") || job.isDone()) break;
                    assertThat(System.nanoTime()).as("Auto-close must reach a lock or finish").isLessThan(deadline);
                    Thread.sleep(10);
                }
                try (var timeout = member.createStatement()) { timeout.execute("SET LOCAL lock_timeout='750ms'"); }
                assertThatCode(() -> {
                    try (var lock = member.prepareStatement("SELECT id FROM support_tickets WHERE id=? FOR UPDATE")) {
                        lock.setObject(1, ticket);
                        lock.executeQuery().close();
                    }
                }).as("Auto-close must not hold a ticket while waiting for the member's farm lock").doesNotThrowAnyException();
                try (var reopen = member.prepareStatement("UPDATE support_tickets SET status='IN_PROGRESS',resolved_at=NULL WHERE id=?")) {
                    reopen.setObject(1, ticket);
                    reopen.executeUpdate();
                }
                member.commit();
                assertThat(job.get(5, TimeUnit.SECONDS)).isZero();
                assertThat(jdbc.queryForObject("SELECT status FROM support_tickets WHERE id=?", String.class, ticket)).isEqualTo("IN_PROGRESS");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE related_resource_id=?", Integer.class, ticket)).isZero();
            } finally {
                member.rollback();
                job.get(10, TimeUnit.SECONDS);
            }
        }
    }
}
