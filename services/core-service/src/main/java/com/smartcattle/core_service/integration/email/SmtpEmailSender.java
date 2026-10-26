package com.smartcattle.core_service.integration.email;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMultipart;
import java.nio.charset.StandardCharsets;

public class SmtpEmailSender implements EmailSender {
    private final ObjectProvider<JavaMailSender> sender;
    private final EmailProperties properties;

    public SmtpEmailSender(ObjectProvider<JavaMailSender> sender, EmailProperties properties) {
        this.sender = sender;
        this.properties = properties;
    }

    @Override
    public boolean available() {
        return isAvailable(sender.getIfAvailable());
    }

    private boolean isAvailable(JavaMailSender mailSender) {
        if (mailSender == null || properties.from().isBlank()) return false;
        if (mailSender instanceof JavaMailSenderImpl impl) {
            return impl.getHost() != null && !impl.getHost().isBlank();
        }
        return true;
    }

    @Override
    public void send(EmailMessage message) {
        JavaMailSender mailSender = sender.getIfAvailable();
        if (!isAvailable(mailSender)) throw new EmailDeliveryException("EMAIL_PROVIDER_UNAVAILABLE");
        try {
            if (message.htmlBody() != null && !message.htmlBody().isBlank()) {
                MimeMessage mail = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(mail, false, StandardCharsets.UTF_8.name());
                helper.setValidateAddresses(true);
                helper.setFrom(properties.from());
                helper.setTo(message.recipient());
                if (!properties.supportTo().isBlank()) helper.setReplyTo(properties.supportTo());
                helper.setSubject(message.subject());
                MimeMultipart alternatives = new MimeMultipart("alternative");
                MimeBodyPart text = new MimeBodyPart();
                text.setText(message.body(), StandardCharsets.UTF_8.name());
                MimeBodyPart html = new MimeBodyPart();
                html.setText(message.htmlBody(), StandardCharsets.UTF_8.name(), "html");
                alternatives.addBodyPart(text);
                alternatives.addBodyPart(html);
                mail.setContent(alternatives);
                mailSender.send(mail);
            } else {
                // Preserve existing plain-text clients of EmailSender.
                SimpleMailMessage mail = new SimpleMailMessage();
                mail.setFrom(properties.from());
                mail.setTo(message.recipient());
                if (!properties.supportTo().isBlank()) mail.setReplyTo(properties.supportTo());
                mail.setSubject(message.subject());
                mail.setText(message.body());
                mailSender.send(mail);
            }
        } catch (MessagingException | RuntimeException ignored) {
            throw new EmailDeliveryException("EMAIL_DELIVERY_FAILED");
        }
    }
}
