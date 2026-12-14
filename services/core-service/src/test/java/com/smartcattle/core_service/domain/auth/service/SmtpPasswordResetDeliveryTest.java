package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.integration.email.EmailMessage;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailSender;
import com.smartcattle.core_service.integration.email.EmailTemplateRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Locale;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmtpPasswordResetDeliveryTest {
    @Mock EmailSender sender;

    @Test
    void resetMailShowsTheSuppliedDeadlineWithoutRecalculatingItAtSendTime() {
        EmailMessage[] captured = new EmailMessage[1];
        EmailSender transport = new EmailSender() {
            public boolean available() { return true; }
            public void send(EmailMessage message) { captured[0] = message; }
        };
        var properties = new EmailProperties("smtp", "fixture@example.test", "help@smartcattle.test", null, "en", null);
        var delivery = new SmtpPasswordResetDelivery(transport, new EmailTemplateRenderer(Locale.ENGLISH),
                properties, "https://smartcattle.test/reset");
        Instant deadline = Instant.parse("2030-03-08T10:00:00Z");
        assertThat(delivery.send("user@example.test", "token", deadline)).isCompletedWithValue(null);
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].body()).contains("Expires at: 08 Mar 2030, 17:00:00 (UTC+07:00)", "#token=token");
        assertThat(captured[0].htmlBody()).contains("Expires at", "08 Mar 2030, 17:00:00 (UTC+07:00)");
    }

    private SmtpPasswordResetDelivery delivery(String resetUrl) {
        EmailProperties properties = new EmailProperties("smtp", "noreply@smartcattle.test",
                "help@smartcattle.test", null, "en", null);
        return new SmtpPasswordResetDelivery(sender, new EmailTemplateRenderer(Locale.ENGLISH), properties, resetUrl);
    }

    @Test
    void sendReturnsCompletedFutureAfterMailIsAccepted() throws Exception {
        when(sender.available()).thenReturn(true);
        var delivery = delivery("https://smartcattle.test/reset");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token", Instant.parse("2030-03-08T10:00:00Z"));

        assertThat(result).isCompletedWithValue(null);
        verify(sender).send(argThat((EmailMessage message) -> message.body().contains("token")
                && message.body().contains("https://smartcattle.test/reset#token=token")));
    }

    @Test
    void superAdminLinkOpensTheAdminConsole() {
        when(sender.available()).thenReturn(true);
        var delivery = new SmtpPasswordResetDelivery(sender, new EmailTemplateRenderer(Locale.ENGLISH),
                new EmailProperties("smtp", "noreply@smartcattle.test", "help@smartcattle.test", null, "en", null),
                "https://app.smartcattle.test/reset-password", "https://admin.smartcattle.test/reset-password");

        assertThat(delivery.sendToPlatformAdministrator("admin@example.test", "token",
                Instant.parse("2030-03-08T10:00:00Z"))).isCompletedWithValue(null);

        verify(sender).send(argThat((EmailMessage message) ->
                message.body().contains("https://admin.smartcattle.test/reset-password#token=token")
                        && !message.body().contains("https://app.smartcattle.test")));
    }

    @Test
    void ownerLinkStaysOnTheOwnerPortalWhenAnAdminUrlIsConfigured() {
        when(sender.available()).thenReturn(true);
        var delivery = new SmtpPasswordResetDelivery(sender, new EmailTemplateRenderer(Locale.ENGLISH),
                new EmailProperties("smtp", "noreply@smartcattle.test", "help@smartcattle.test", null, "en", null),
                "https://app.smartcattle.test/reset-password", "https://admin.smartcattle.test/reset-password");

        assertThat(delivery.send("owner@example.test", "token", Instant.parse("2030-03-08T10:00:00Z")))
                .isCompletedWithValue(null);

        verify(sender).send(argThat((EmailMessage message) ->
                message.body().contains("https://app.smartcattle.test/reset-password#token=token")
                        && !message.body().contains("https://admin.smartcattle.test")));
    }

    @Test
    void superAdminFallsBackToTheAccountLinkWhenNoAdminUrlIsConfigured() {
        when(sender.available()).thenReturn(true);
        var delivery = delivery("https://smartcattle.test/reset");

        assertThat(delivery.sendToPlatformAdministrator("admin@example.test", "token",
                Instant.parse("2030-03-08T10:00:00Z"))).isCompletedWithValue(null);

        verify(sender).send(argThat((EmailMessage message) ->
                message.body().contains("https://smartcattle.test/reset#token=token")));
    }

    @Test
    void sendReturnsFailedFutureWhenSmtpRejectsMessage() {
        when(sender.available()).thenReturn(true);
        doThrow(new IllegalStateException("smtp unavailable"))
                .when(sender).send(any(EmailMessage.class));
        var delivery = delivery("");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token", Instant.parse("2030-03-08T10:00:00Z"));

        assertThat(result).isCompletedExceptionally();
    }

    @Test
    void missingOrExpiredDeadlineCannotDeliverALink() {
        when(sender.available()).thenReturn(true);
        var delivery = delivery("https://smartcattle.test/reset");
        assertThat(delivery.send("user@example.test", "token", null)).isCompletedExceptionally();
        assertThat(delivery.send("user@example.test", "token", Instant.EPOCH)).isCompletedExceptionally();
        verify(sender, never()).send(any());
    }
}
