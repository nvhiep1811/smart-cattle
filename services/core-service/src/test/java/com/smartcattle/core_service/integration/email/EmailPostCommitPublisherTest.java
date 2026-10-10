package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class EmailPostCommitPublisherTest {
    @Autowired PlatformTransactionManager tx;
    @Autowired EmailPostCommitPublisher publisher;
    @Autowired JdbcTemplate jdbc;

    @Test
    void queuesOnlyAfterCommitAndSkipsRollback() {
        String committedKey = "post-commit:" + UUID.randomUUID();
        String rolledBackKey = "post-rollback:" + UUID.randomUUID();
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                "owner@example.test", Locale.ENGLISH, Map.of("supportUrl", "https://smartcattle.test/support"), Map.of(), null);
        try {
            new TransactionTemplate(tx).executeWithoutResult(status -> {
                publisher.publish(committedKey, request);
                assertThat(count(committedKey)).isZero();
            });
            assertThat(count(committedKey)).isEqualTo(1);
            new TransactionTemplate(tx).executeWithoutResult(status -> {
                publisher.publish(rolledBackKey, request);
                status.setRollbackOnly();
            });
            assertThat(count(rolledBackKey)).isZero();
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN (?,?)", committedKey, rolledBackKey);
        }
    }

    private int count(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?", Integer.class, key);
    }
}
