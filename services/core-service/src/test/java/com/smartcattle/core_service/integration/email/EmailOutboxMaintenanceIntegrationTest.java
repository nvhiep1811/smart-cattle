package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.email.outbox.delivery-enabled=false",
        "app.email.outbox.max-attempts=2",
        "spring.flyway.default-schema=phase_email_maintenance_verify",
        "spring.jpa.properties.hibernate.default_schema=phase_email_maintenance_verify",
        "spring.datasource.hikari.schema=phase_email_maintenance_verify"
})
class EmailOutboxMaintenanceIntegrationTest {
    // Test one explicit maintenance pass, not a race with Spring's initial scheduled callback.
    // The maintenance/claim/result services and PostgreSQL transactions remain real.
    @MockitoBean TaskScheduler taskScheduler;
    @Autowired EmailOutboxClaimService claims;
    @Autowired EmailOutboxExpiryService maintenance;
    @Autowired EmailOutboxResultService results;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private final String prefix = "maintenance:" + UUID.randomUUID() + ":";

    @AfterEach
    void removeFixtures() {
        jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", prefix + "%");
    }

    @Test
    void claimDoesNotSweepExpiredBacklogAndStillFindsRunnableMessage() {
        seed("expired", 205, "PENDING", 0, true);
        seed("exhausted", 205, "SENDING", 2, false);
        seed("runnable", 1, "PENDING", 0, false);

        var claimed = claims.claimBatch(Instant.now());

        assertThat(claimed).hasSize(1);
        assertThat(claimed.getFirst().recipient()).isEqualTo("runnable@example.test");
        assertThat(count("expired", "PENDING")).as("claim must not maintain unrelated rows").isEqualTo(205);
        assertThat(count("exhausted", "SENDING")).isEqualTo(205);
    }

    @Test
    void eachMaintenancePassHasSeparateBoundedBudgetsAndEventuallyDrainsBacklog() {
        seed("expired", 205, "PENDING", 0, true);
        seed("exhausted", 205, "SENDING", 2, false);
        seed("pending-exhausted", 1, "PENDING", 2, false);
        seed("runnable", 1, "PENDING", 0, false);

        maintenance.purgeExpired();

        assertThat(count("expired", "DEAD")).isEqualTo(100);
        assertThat(count("exhausted", "DEAD")).isEqualTo(100);
        assertThat(count("pending-exhausted", "DEAD")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ? AND status='DEAD'
                    AND (secret_payload IS NOT NULL OR lease_token IS NOT NULL OR leased_until IS NOT NULL)
                """, Integer.class, prefix + "%")).isZero();
        assertThat(claims.claimBatch(Instant.now()).getFirst().recipient()).isEqualTo("runnable@example.test");

        maintenance.purgeExpired();
        maintenance.purgeExpired();

        assertThat(count("expired", "DEAD")).isEqualTo(205);
        assertThat(count("exhausted", "DEAD")).isEqualTo(205);
        assertThat(count("pending-exhausted", "DEAD")).isEqualTo(1);
    }

    @Test
    void expiredMessagesKeepExpiryReasonWhenExhaustedBacklogExceedsMaintenanceBudget() {
        seed("expired-exhausted", 205, "SENDING", 2, true);
        maintenance.purgeExpired();

        assertThat(count("expired-exhausted", "DEAD")).isEqualTo(100);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ? AND error_code='EMAIL_EXPIRED'
                """, Integer.class, prefix + "expired-exhausted:%")).isEqualTo(100);
        assertThat(claims.claimBatch(Instant.now())).isEmpty();
        assertThat(count("expired-exhausted", "SENDING")).isEqualTo(105);
    }

    @Test
    void terminalPayloadRedactionHasItsOwnBoundedBudgetAndPreservesDedupeTombstones() {
        seed("terminal", 205, "SENT", 1, false);
        jdbc.update("UPDATE email_outbox SET updated_at=? WHERE idempotency_key LIKE ?",
                Timestamp.from(Instant.now().minusSeconds(31L * 86400)), prefix + "terminal:%");

        maintenance.purgeExpired();

        assertThat(redactedCount()).isEqualTo(100);
        maintenance.purgeExpired();
        maintenance.purgeExpired();
        assertThat(redactedCount()).isEqualTo(205);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?
                    AND (recipient<>'' OR plain_variables<>'{}'::jsonb OR secret_payload IS NOT NULL
                        OR payload_fingerprint IS NULL)
                """, Integer.class, prefix + "terminal:%")).isZero();
    }

    @Test
    void maintenancePreservesLiveLeasesAndRetryableExpiredLeaseCanBeReclaimed() {
        seed("live", 1, "SENDING", 2, false);
        jdbc.update("UPDATE email_outbox SET leased_until=? WHERE idempotency_key LIKE ?",
                Timestamp.from(Instant.now().plusSeconds(600)), prefix + "live:%");
        seed("recoverable", 1, "SENDING", 1, false);
        UUID staleToken = jdbc.queryForObject("SELECT lease_token FROM email_outbox WHERE idempotency_key LIKE ?",
                UUID.class, prefix + "recoverable:%");

        maintenance.purgeExpired();
        assertThat(count("live", "SENDING")).isEqualTo(1);
        assertThat(count("recoverable", "SENDING")).isEqualTo(1);
        var recovered = claims.claimBatch(Instant.now()).getFirst();
        assertThat(recovered.recipient()).isEqualTo("recoverable@example.test");
        assertThat(recovered.attempts()).isEqualTo(2);
        assertThat(results.markSent(recovered.id(), staleToken, Instant.now())).isFalse();
        assertThat(results.markSent(recovered.id(), recovered.leaseToken(), Instant.now())).isTrue();
    }

    @Test
    void maintenanceSkipsLockedExpiredRowsWithoutBlockingRunnableClaims() throws Exception {
        seed("expired", 2, "PENDING", 0, true);
        seed("runnable", 1, "PENDING", 0, false);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var holder = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM email_outbox WHERE idempotency_key LIKE ? ORDER BY id LIMIT 1 FOR UPDATE",
                        prefix + "expired:%");
                locked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("fixture lock timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            // Bound a broken query's wait; do not leave an orphan connection holding the fixture lock.
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout='1s'");
                maintenance.purgeExpired();
                assertThat(count("expired", "DEAD")).isEqualTo(1);
                assertThat(claims.claimBatch(Instant.now()).getFirst().recipient()).isEqualTo("runnable@example.test");
            });
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            maintenance.purgeExpired();
            assertThat(count("expired", "DEAD")).isEqualTo(2);
        } finally {
            release.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private int count(String category, String state) {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ? AND status=?",
                Integer.class, prefix + category + ":%", state);
    }

    private int redactedCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ? AND payload_redacted_at IS NOT NULL
                """, Integer.class, prefix + "terminal:%");
    }

    private void seed(String category, int size, String state, int attempts, boolean expired) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables,
                    secret_payload,status,attempts,next_attempt_at,expires_at,lease_token,leased_until,created_at,updated_at)
                SELECT gen_random_uuid(),? || n::text,?,'PASSWORD_RESET_NOTICE','en','{}'::jsonb,
                    decode('01','hex'),?,?,?, ?,CASE WHEN ?='SENDING' THEN gen_random_uuid() ELSE NULL END,
                    CASE WHEN ?='SENDING' THEN ?::timestamptz ELSE NULL END,?,?
                FROM generate_series(1,?) AS n
                """, prefix + category + ":", category + "@example.test", state, attempts,
                Timestamp.from(now.minusSeconds(60)), expired ? Timestamp.from(now.minusSeconds(30)) : null,
                state, state, Timestamp.from(now.minusSeconds(10)), Timestamp.from(now), Timestamp.from(now), size);
    }
}
