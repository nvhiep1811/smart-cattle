package com.smartcattle.core_service.integration.email;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "app.email.outbox.delivery-enabled=false")
class EmailOutboxExpiryIntegrationTest {
    @Autowired EmailOutboxService outbox;
    @Autowired EmailOutboxExpiryService expiry;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void expiredSecretIsPurgedEvenWhenDeliveryIsDisabled() {
        String key = "email-expiry:" + UUID.randomUUID();
        try {
            new TransactionTemplate(transactions).execute(status -> outbox.enqueue(key,
                    new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                            "owner@example.test", Locale.ENGLISH, Map.of(),
                            Map.of("actionUrl", "https://smartcattle.test/verify#secret"),
                            Instant.now().plusSeconds(600))));
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                    byte[].class, key)).isNotNull();
            jdbc.update("UPDATE email_outbox SET expires_at=? WHERE idempotency_key=?",
                    Timestamp.from(Instant.now().minusSeconds(1)), key);
            expiry.purgeExpired();
            assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?",
                    String.class, key)).isEqualTo("DEAD");
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                    byte[].class, key)).isNull();
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key=?", key);
        }
    }
}
