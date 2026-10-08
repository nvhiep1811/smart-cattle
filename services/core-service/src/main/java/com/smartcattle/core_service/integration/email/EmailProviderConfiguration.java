package com.smartcattle.core_service.integration.email;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Locale;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
public class EmailProviderConfiguration {
    public EmailSender emailSender(EmailProperties properties, SmtpEmailSender smtp) {
        if ("smtp".equals(properties.provider())) return smtp;
        throw new IllegalArgumentException("Unsupported email provider");
    }

    @Bean
    EmailSender selectedEmailSender(EmailProperties properties, ObjectProvider<JavaMailSender> sender) {
        return emailSender(properties, new SmtpEmailSender(sender, properties));
    }

    @Bean
    EmailTemplateRenderer emailTemplateRenderer(EmailProperties properties) {
        return new EmailTemplateRenderer(Locale.forLanguageTag(properties.defaultLocale()),
                ZoneId.of(properties.defaultTimeZone()));
    }

    @Bean
    EmailOutboxPayloadCipher emailOutboxPayloadCipher(EmailProperties properties) {
        return new EmailOutboxPayloadCipher(properties.outbox().encryptionKey());
    }
}
