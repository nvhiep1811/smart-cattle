package com.smartcattle.core_service.domain.auth.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmtpPasswordResetDeliveryTest {
    @Mock ObjectProvider<JavaMailSender> sender;
    @Mock JavaMailSender mailSender;

    @Test
    void sendReturnsCompletedFutureAfterMailIsAccepted() throws Exception {
        when(sender.getIfAvailable()).thenReturn(mailSender);
        var delivery = new SmtpPasswordResetDelivery(sender, "noreply@smartcattle.test", "https://smartcattle.test/reset");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token");

        assertThat(result).isCompletedWithValue(null);
        verify(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    void sendReturnsFailedFutureWhenSmtpRejectsMessage() {
        when(sender.getIfAvailable()).thenReturn(mailSender);
        doThrow(new IllegalStateException("smtp unavailable"))
                .when(mailSender).send(any(SimpleMailMessage.class));
        var delivery = new SmtpPasswordResetDelivery(sender, "noreply@smartcattle.test", "");

        CompletableFuture<Void> result = delivery.send("user@example.test", "token");

        assertThat(result).isCompletedExceptionally();
    }
}
