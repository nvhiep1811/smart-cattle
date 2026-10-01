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
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmtpPasswordResetDeliveryTest {
    @Mock EmailSender sender;

    private SmtpPasswordResetDelivery delivery(String resetUrl) {
        EmailProperties properties = new EmailProperties("smtp", "noreply@smartcattle.test",
                "help@smartcattle.test", null, "en", null);
        return new SmtpPasswordResetDelivery(sender, new EmailTemplateRenderer(Locale.ENGLISH), properties, resetUrl);
    }

    @Test
    void sendReturnsCompletedFutureAfterMailIsAccepted() throws Exception {
        when(sender.available()).thenReturn(true);
        var delivery = delivery("https://smartcattle.test/reset");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token");

        assertThat(result).isCompletedWithValue(null);
        verify(sender).send(argThat((EmailMessage message) -> message.body().contains("token")
                && message.body().contains("https://smartcattle.test/reset#token=token")));
    }

    @Test
    void sendReturnsFailedFutureWhenSmtpRejectsMessage() {
        when(sender.available()).thenReturn(true);
        doThrow(new IllegalStateException("smtp unavailable"))
                .when(sender).send(any(EmailMessage.class));
        var delivery = delivery("");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token");

        assertThat(result).isCompletedExceptionally();
    }
}
