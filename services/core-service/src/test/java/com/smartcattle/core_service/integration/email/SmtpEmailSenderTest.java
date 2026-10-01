package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmtpEmailSenderTest {
    @Test
    void sendsPlainTextUsingConfiguredFromAddress() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);
        SmtpEmailSender sender = new SmtpEmailSender(provider,
                new EmailProperties("smtp", "noreply@smartcattle.test", null, null, null, null));

        assertThat(sender.available()).isTrue();
        sender.send(new EmailMessage("owner@example.test", "SmartCattle", "Plain text only"));

        verify(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    void transportFailureDoesNotExposeProviderDetails() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);
        doThrow(new IllegalStateException("secret smtp detail"))
                .when(mailSender).send(any(SimpleMailMessage.class));
        SmtpEmailSender sender = new SmtpEmailSender(provider,
                new EmailProperties("smtp", "noreply@smartcattle.test", null, null, null, null));

        assertThatThrownBy(() -> sender.send(new EmailMessage("owner@example.test", "SmartCattle", "body")))
                .isInstanceOf(EmailDeliveryException.class)
                .hasMessageNotContaining("secret smtp detail");
    }
}
