package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import jakarta.mail.Multipart;
import jakarta.mail.internet.MimeMessage;
import java.util.Locale;
import java.util.Map;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmtpEmailSenderTest {
    @Test
    void mimeTransportFailureDoesNotExposeContentOrProviderCause() {
        CapturingSender transport = new CapturingSender() {
            @Override public void send(MimeMessage message) {
                throw new IllegalStateException("SECRET-TOKEN and provider credentials");
            }
        };
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(transport);
        SmtpEmailSender sender = new SmtpEmailSender(provider,
                new EmailProperties("smtp", "notify@smartcattle.test", "support@smartcattle.test", null, "vi", null));
        assertThatThrownBy(() -> sender.send(new EmailMessage("owner@example.test", "SmartCattle",
                "SECRET-TOKEN", "<p>SECRET-TOKEN</p>")))
                .isInstanceOf(EmailDeliveryException.class).hasMessage("EMAIL_DELIVERY_FAILED").hasNoCause();
    }

    @Test
    void renderedMailContainsUtf8HtmlAndTextAlternativesWithSupportReplyTo() throws Exception {
        CapturingSender transport = new CapturingSender();
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(transport);
        SmtpEmailSender sender = new SmtpEmailSender(provider,
                new EmailProperties("smtp", "notify@smartcattle.test", "support@smartcattle.test", null, "vi", null));
        EmailMessage mail = new EmailTemplateRenderer(Locale.forLanguageTag("vi")).render(
                new EmailTemplateRequest(EmailTemplate.WORKER_INVITATION, "worker@example.test", null,
                        Map.of("farmName", "Trang trại Đồng Xanh"),
                        Map.of("actionUrl", "https://smartcattle.test/invite#token=abc"), null));
        sender.send(mail);
        assertThat(transport.message).as("HTML email must use MIME transport").isNotNull();
        // Serialize as JavaMail's real transport does, then assert the wire representation.
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        transport.message.writeTo(wire);
        MimeMessage received = new MimeMessage(transport.getSession(), new ByteArrayInputStream(wire.toByteArray()));
        assertThat(received.getSubject()).contains("Lời mời");
        assertThat(received.getFrom()[0].toString()).isEqualTo("notify@smartcattle.test");
        assertThat(received.getReplyTo()[0].toString()).isEqualTo("support@smartcattle.test");
        assertThat(received.getAllRecipients()[0].toString()).isEqualTo("worker@example.test");
        Multipart parts = (Multipart) received.getContent();
        assertThat(parts.getContentType()).startsWith("multipart/alternative");
        assertThat(parts.getCount()).isEqualTo(2);
        assertThat(parts.getBodyPart(0).getContentType()).contains("text/plain", "UTF-8");
        assertThat(parts.getBodyPart(1).getContentType()).contains("text/html", "UTF-8");
        assertThat(parts.getBodyPart(0).getContent().toString()).contains("Trang trại Đồng Xanh", "#token=abc");
        assertThat(parts.getBodyPart(1).getContent().toString()).contains("Trang trại Đồng Xanh", "<h1", "#token=abc");
    }

    private static class CapturingSender extends JavaMailSenderImpl {
        MimeMessage message;
        CapturingSender() { setHost("smtp.resend.com"); }
        @Override public void send(MimeMessage message) { this.message = message; }
        @Override public void send(SimpleMailMessage message) { /* No external SMTP during tests. */ }
    }
    @Test
    void sendsPlainTextUsingConfiguredFromAddress() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        @SuppressWarnings("unchecked") ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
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
        @SuppressWarnings("unchecked") ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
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
