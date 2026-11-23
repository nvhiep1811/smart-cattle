package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class EmailOutboxMigrationIntegrationTest {
    @Autowired JdbcTemplate jdbc;

    @Test
    void outboxHasDurableSecretAndIdempotencyColumns() {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema=current_schema() AND table_name='email_outbox'
                  AND column_name IN ('idempotency_key','plain_variables','secret_payload','next_attempt_at',
                                      'lease_token','leased_until','expires_at','sent_at','error_code')
                """, Integer.class);
        assertThat(count).isEqualTo(9);
        String plainType = jdbc.queryForObject("""
                SELECT data_type FROM information_schema.columns
                WHERE table_schema=current_schema() AND table_name='email_outbox' AND column_name='plain_variables'
                """, String.class);
        assertThat(plainType).isEqualTo("jsonb");
    }
}
