package com.smartcattle.core_service.integration.email;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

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
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(properties.from());
        mail.setTo(message.recipient());
        mail.setSubject(message.subject());
        mail.setText(message.body());
        try {
            mailSender.send(mail);
        } catch (RuntimeException ignored) {
            throw new EmailDeliveryException("EMAIL_DELIVERY_FAILED");
        }
    }
}
