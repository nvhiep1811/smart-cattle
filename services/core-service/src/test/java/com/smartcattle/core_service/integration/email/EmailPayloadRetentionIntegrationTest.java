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
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.email.outbox.delivery-enabled=false")
@Transactional
class EmailPayloadRetentionIntegrationTest {
    @Autowired EmailOutboxRepository repository;
    @Autowired EmailOutboxExpiryService expiry;
    @Autowired JdbcTemplate jdbc;

    @Test void terminalPayloadIsErasedAfterThirtyDaysButDeduplicationSurvives() {
        String key = "retention:" + UUID.randomUUID();
        var request = new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_RECEIPT, "fixture@example.test",
                Locale.ENGLISH, Map.of("ticketId", "fixture-secret-note"), Map.of(), null);
        UUID id = repository.insert(key, request, "{\"ticketId\":\"fixture-secret-note\"}", null, Instant.now());
        jdbc.update("UPDATE email_outbox SET status='SENT',updated_at=?,sent_at=? WHERE id=?",
                Timestamp.from(Instant.now().minusSeconds(31L*86400)), Timestamp.from(Instant.now().minusSeconds(31L*86400)), id);
        expiry.purgeExpired();
        assertThat(jdbc.queryForObject("SELECT recipient || plain_variables::text FROM email_outbox WHERE id=?", String.class, id))
                .doesNotContain("fixture@example.test", "fixture-secret-note");
        assertThat(repository.insert(key, request, "{\"ticketId\":\"fixture-secret-note\"}", null, Instant.now())).isEqualTo(id);
        var changed = new EmailTemplateRequest(request.template(), "other@example.test", request.locale(), request.variables(), Map.of(), null);
        assertThatThrownBy(() -> repository.insert(key, changed, "{\"ticketId\":\"fixture-secret-note\"}", null, Instant.now()))
                .hasMessageContaining("key reused");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?", Integer.class, key)).isEqualTo(1);
    }

    @Test void activeAndRecentlyFinishedEmailPayloadsAreNotErased() {
        for (String state : new String[]{"PENDING", "SENDING", "SENT", "DEAD", "CANCELED"}) {
            var request = new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_RECEIPT, "keep@example.test", Locale.ENGLISH, Map.of(), Map.of(), null);
            UUID id = repository.insert("keep:" + UUID.randomUUID(), request, "{}", null, Instant.now());
            boolean leased = state.equals("SENDING");
            jdbc.update("UPDATE email_outbox SET status=?,lease_token=?,leased_until=?,updated_at=? WHERE id=?", state,
                    leased ? UUID.randomUUID() : null, leased ? Timestamp.from(Instant.now().plusSeconds(600)) : null,
                    Timestamp.from(Instant.now().minusSeconds((state.equals("PENDING") || leased) ? 40L*86400 : 1)), id);
            expiry.purgeExpired();
            assertThat(jdbc.queryForObject("SELECT recipient FROM email_outbox WHERE id=?", String.class, id)).isEqualTo("keep@example.test");
        }
    }
}
