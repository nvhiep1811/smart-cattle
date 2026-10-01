package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.email.outbox.batch-size=1",
        "spring.flyway.default-schema=phase_email_concurrency_verify",
        "spring.jpa.properties.hibernate.default_schema=phase_email_concurrency_verify",
        "spring.datasource.hikari.schema=phase_email_concurrency_verify"
})
class EmailOutboxConcurrencyIntegrationTest {
    @Autowired EmailOutboxService outbox;
    @Autowired EmailOutboxClaimService claims;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void competingClaimersReceiveDifferentMessages() throws Exception {
        String firstKey = "email-concurrent:" + UUID.randomUUID();
        String secondKey = "email-concurrent:" + UUID.randomUUID();
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_RECEIPT,
                "owner@example.test", Locale.ENGLISH,
                Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1"), Map.of(), null);
        UUID first = new TransactionTemplate(transactions).execute(s -> outbox.enqueue(firstKey, request));
        UUID second = new TransactionTemplate(transactions).execute(s -> outbox.enqueue(secondKey, request));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE id IN (?,?) AND status='PENDING'",
                Integer.class, first, second)).isEqualTo(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            Future<List<EmailOutboxClaimService.ClaimedEmail>> a = executor.submit(() -> {
                start.await();
                return claims.claimBatch(Instant.now());
            });
            Future<List<EmailOutboxClaimService.ClaimedEmail>> b = executor.submit(() -> {
                start.await();
                return claims.claimBatch(Instant.now());
            });
            start.countDown();
            assertThat(a.get()).hasSize(1);
            assertThat(b.get()).hasSize(1);
            assertThat(a.get().getFirst().id()).isNotEqualTo(b.get().getFirst().id());
            assertThat(List.of(a.get().getFirst().id(), b.get().getFirst().id())).containsExactlyInAnyOrder(first, second);
        } finally {
            jdbc.update("DELETE FROM email_outbox WHERE id IN (?,?)", first, second);
        }
    }
}
