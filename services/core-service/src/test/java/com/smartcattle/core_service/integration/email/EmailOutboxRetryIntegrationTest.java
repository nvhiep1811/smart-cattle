package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.email.outbox.max-attempts=2",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "spring.flyway.default-schema=phase_email_retry_verify",
        "spring.jpa.properties.hibernate.default_schema=phase_email_retry_verify",
        "spring.datasource.hikari.schema=phase_email_retry_verify"
})
class EmailOutboxRetryIntegrationTest {
    @Autowired EmailOutboxService outbox;
    @Autowired EmailOutboxClaimService claims;
    @Autowired EmailOutboxResultService results;
    @Autowired EmailOutboxExpiryService expiry;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void failureRetriesWithDelayAndStaleLeaseCannotComplete() {
        UUID id = enqueue("retry", null);
        Instant started = Instant.now();
        try {
            EmailOutboxClaimService.ClaimedEmail first = claims.claimBatch(started).stream()
                    .filter(item -> item.id().equals(id)).findFirst().orElseThrow();
            assertThat(results.markFailed(id, first.leaseToken(), started, "EMAIL_DELIVERY_FAILED")).isTrue();
            assertThat(results.markSent(id, first.leaseToken(), started.plusSeconds(1))).isFalse();
            assertThat(claims.claimBatch(started.plusSeconds(1))).isEmpty();
            EmailOutboxClaimService.ClaimedEmail second = claims.claimBatch(started.plusSeconds(3600)).stream()
                    .filter(item -> item.id().equals(id)).findFirst().orElseThrow();
            assertThat(second.attempts()).isEqualTo(2);
            assertThat(results.markFailed(id, second.leaseToken(), started.plusSeconds(3600), "EMAIL_DELIVERY_FAILED"))
                    .isTrue();
            assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE id=?", String.class, id))
                    .isEqualTo("DEAD");
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE id=?", id);
        }
    }

    @Test
    void expiredSecretMailIsDiscardedAndCiphertextCleared() {
        UUID id = enqueue("expiry", Instant.now().plusSeconds(5));
        try {
            jdbc.update("UPDATE email_outbox SET expires_at=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), id);
            assertThat(claims.claimBatch(Instant.now()).stream()
                    .noneMatch(item -> item.id().equals(id))).isTrue();
            expiry.purgeExpired();
            assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE id=?", String.class, id))
                    .isEqualTo("DEAD");
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE id=?", byte[].class, id))
                    .isNull();
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE id=?", id);
        }
    }

    @Test
    void cancelClearsAnUnsentSecretAndPreventsClaim() {
        String key = "email-cancel:" + UUID.randomUUID();
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.WORKER_INVITATION,
                "worker@example.test", Locale.ENGLISH, Map.of("farmName", "Farm A"),
                Map.of("actionUrl", "https://smartcattle.test/accept#token=secret"), Instant.now().plusSeconds(60));
        UUID id = new TransactionTemplate(transactions).execute(status -> outbox.enqueue(key, request));
        try {
            boolean canceled = Boolean.TRUE.equals(new TransactionTemplate(transactions)
                    .execute(status -> outbox.cancel(key)));
            assertThat(canceled).isTrue();
            assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE id=?", String.class, id))
                    .isEqualTo("CANCELED");
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE id=?", byte[].class, id))
                    .isNull();
            assertThat(claims.claimBatch(Instant.now()).stream().noneMatch(item -> item.id().equals(id))).isTrue();
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE id=?", id);
        }
    }

    private UUID enqueue(String category, Instant expiresAt) {
        String key = "email-" + category + ":" + UUID.randomUUID();
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                "owner@example.test", Locale.ENGLISH, Map.of(),
                Map.of("actionUrl", "https://smartcattle.test/verify#token=secret-abc"), expiresAt);
        return new TransactionTemplate(transactions).execute(status -> outbox.enqueue(key, request));
    }
}
