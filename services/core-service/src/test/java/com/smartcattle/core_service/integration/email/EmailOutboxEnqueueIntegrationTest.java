package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class EmailOutboxEnqueueIntegrationTest {
    @Autowired EmailOutboxService outbox;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void sameBusinessEventQueuesOneMessageAndKeepsTokenOutOfPlainJson() {
        String key = "email-it:" + UUID.randomUUID();
        Instant expiry = Instant.parse("2030-01-01T00:00:00Z");
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                "owner@example.test", Locale.ENGLISH, Map.of(),
                Map.of("actionUrl", "https://smartcattle.test/verify#token=secret-abc"), expiry);
        try {
            UUID first = new TransactionTemplate(transactions).execute(status -> outbox.enqueue(key, request));
            UUID second = new TransactionTemplate(transactions).execute(status -> outbox.enqueue(key, request));

            assertThat(first).isEqualTo(second);
            EmailTemplateRequest differentRecipient = new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                    "other@example.test", Locale.ENGLISH, Map.of(), request.secretVariables(), expiry);
            assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(
                    status -> outbox.enqueue(key, differentRecipient)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("key reused");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?", Integer.class, key))
                    .isEqualTo(1);
            String plain = jdbc.queryForObject("SELECT plain_variables::text FROM email_outbox WHERE idempotency_key=?",
                    String.class, key);
            byte[] encrypted = jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                    byte[].class, key);
            assertThat(plain).doesNotContain("secret-abc");
            assertThat(new String(encrypted, StandardCharsets.UTF_8)).doesNotContain("secret-abc");
            assertThat(jdbc.queryForObject("SELECT expires_at FROM email_outbox WHERE idempotency_key=?",
                    java.sql.Timestamp.class, key).toInstant()).isEqualTo(expiry);
        } finally {
            if (jdbc.queryForObject("SELECT to_regclass('email_outbox')", String.class) != null) {
                jdbc.update("DELETE FROM email_outbox WHERE idempotency_key=?", key);
            }
        }
    }

    @Test
    void queueEntryRollsBackWithItsBusinessTransaction() {
        String key = "email-rollback-it:" + UUID.randomUUID();
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_RECEIPT,
                "owner@example.test", Locale.ENGLISH,
                Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1"), Map.of(), null);

        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            outbox.enqueue(key, request);
            throw new IllegalStateException("business rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?", Integer.class, key))
                .isZero();
    }
}
