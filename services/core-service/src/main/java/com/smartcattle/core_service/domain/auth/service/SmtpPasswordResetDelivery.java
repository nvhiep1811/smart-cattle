package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailSender;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRenderer;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Service
public class SmtpPasswordResetDelivery implements PasswordResetDelivery {
    private final EmailSender sender;
    private final EmailTemplateRenderer renderer;
    private final EmailProperties properties;
    private final String resetUrl;

    public SmtpPasswordResetDelivery(EmailSender sender, EmailTemplateRenderer renderer, EmailProperties properties,
            @Value("${app.password-reset.url:}") String resetUrl) {
        this.sender = sender;
        this.renderer = renderer;
        this.properties = properties;
        this.resetUrl = resetUrl != null ? resetUrl.trim() : "";
    }

    @Override
    public boolean available() {
        return sender.available() && (resetUrl.isBlank() || resetUrl.startsWith("http://")
                || resetUrl.startsWith("https://"));
    }

    @Async("mailExecutor")
    @Override
    public CompletableFuture<Void> send(String email, String token, Instant expiresAt) {
        if (!available() || expiresAt == null || !expiresAt.isAfter(Instant.now())) {
            return CompletableFuture.failedFuture(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        }
        try {
            Map<String, String> secrets = new HashMap<>();
            secrets.put("token", token);
            if (!resetUrl.isBlank()) secrets.put("actionUrl", resetUrl + "#token=" + token);
            EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET,
                    email, Locale.forLanguageTag(properties.defaultLocale()), Map.of(), secrets, expiresAt);
            sender.send(renderer.render(request));
            return CompletableFuture.completedFuture(null);
        } catch (RuntimeException ignored) {
            return CompletableFuture.failedFuture(
                new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Password reset email delivery failed"));
        }
    }
}
