package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.email.outbox.batch-size=3",
        "app.email.outbox.delivery-enabled=false",
        "spring.flyway.default-schema=phase_email_jit_verify",
        "spring.jpa.properties.hibernate.default_schema=phase_email_jit_verify",
        "spring.datasource.hikari.schema=phase_email_jit_verify"
})
class EmailOutboxJustInTimeIntegrationTest {
    @Autowired EmailOutboxService outbox;
    @Autowired EmailOutboxClaimService claims;
    @Autowired EmailOutboxResultService results;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired EmailTemplateRenderer renderer;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void slowFirstSendDoesNotLeaseWaitingMessagesAndOtherWorkerCanDeliverThem() throws Exception {
        List<UUID> ids = IntStream.range(0, 3).mapToObj(index ->
                new TransactionTemplate(transactions).execute(status -> outbox.enqueue(
                        "email-jit:" + UUID.randomUUID(), new EmailTemplateRequest(
                                EmailTemplate.SUPPORT_TICKET_RECEIPT, "owner@example.test", Locale.ENGLISH,
                                Map.of("ticketId", "JIT-" + index, "ticketUrl", "https://smartcattle.test/support"),
                                Map.of(), null)))).toList();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        Map<String, Integer> sends = new ConcurrentHashMap<>();
        EmailSender sender = new EmailSender() {
            @Override public boolean available() { return true; }
            @Override public void send(EmailMessage message) {
                if (first.compareAndSet(true, false)) {
                    entered.countDown();
                    try {
                        if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test sender timed out");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }
                sends.merge(message.body(), 1, (a, b) -> a + b);
            }
        };
        EmailProperties settings = new EmailProperties("smtp", "noreply@example.test", null, null, "vi",
                new EmailProperties.Outbox(true, "", null, 3, Duration.ofMinutes(1), null, 0));
        EmailOutboxWorker worker = new EmailOutboxWorker(claims, results, renderer, cipher,
                JsonMapper.builder().build(), sender, settings, List.of());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(worker::dispatchOnce);
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE status='SENDING'", Integer.class))
                    .as("Only the message being sent is leased, not the rest of the batch").isEqualTo(1);
            worker.dispatchOnce();
            assertThat(sends).hasSize(2);
            release.countDown();
            pending.get(10, TimeUnit.SECONDS);
            assertThat(sends).hasSize(3);
            assertThat(sends.values()).containsOnly(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE status='SENT'", Integer.class))
                    .isEqualTo(3);
        } finally {
            release.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
            ids.forEach(id -> jdbc.update("DELETE FROM email_outbox WHERE id=?", id));
        }
    }
}
