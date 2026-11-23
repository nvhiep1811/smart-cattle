package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailOutboxWorkerTest {
    @Test
    void sendsAfterClaimTransactionHasClosed() {
        EmailOutboxClaimService claims = mock(EmailOutboxClaimService.class);
        EmailOutboxResultService results = mock(EmailOutboxResultService.class);
        UUID id = UUID.randomUUID();
        UUID lease = UUID.randomUUID();
        when(claims.claimBatch(any())).thenReturn(List.of(new EmailOutboxClaimService.ClaimedEmail(
                id, lease, "owner@example.test", EmailTemplate.SUPPORT_TICKET_RECEIPT,
                Locale.ENGLISH, "{\"ticketId\":\"T1\",\"ticketUrl\":\"https://smartcattle.test/support/T1\"}",
                null, null, 1))).thenReturn(List.of());
        AtomicBoolean transactionDuringSend = new AtomicBoolean(true);
        AtomicBoolean mailSent = new AtomicBoolean(false);
        EmailSender sender = new EmailSender() {
            @Override public boolean available() { return true; }
            @Override public void send(EmailMessage message) {
                transactionDuringSend.set(TransactionSynchronizationManager.isActualTransactionActive());
                mailSent.set(message.body().contains("T1"));
            }
        };
        EmailProperties properties = new EmailProperties("smtp", "noreply@smartcattle.test", null, null, "vi",
                new EmailProperties.Outbox(true, "", null, 0, null, null, 0));
        EmailOutboxWorker worker = new EmailOutboxWorker(claims, results,
                new EmailTemplateRenderer(Locale.forLanguageTag("vi")), new EmailOutboxPayloadCipher(""),
                JsonMapper.builder().build(), sender, properties, List.of());

        worker.dispatchOnce();

        assertThat(mailSent.get()).isTrue();
        assertThat(transactionDuringSend.get()).isFalse();
        verify(results).markSent(eq(id), eq(lease), any(Instant.class));
    }
}
