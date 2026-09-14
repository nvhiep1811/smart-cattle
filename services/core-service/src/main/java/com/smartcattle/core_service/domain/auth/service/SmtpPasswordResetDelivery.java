package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
public class SmtpPasswordResetDelivery implements PasswordResetDelivery {
    private final ObjectProvider<JavaMailSender> sender;
    private final String from;
    private final String resetUrl;

    public SmtpPasswordResetDelivery(ObjectProvider<JavaMailSender> sender,
            @Value("${app.password-reset.from:}") String from,
            @Value("${app.password-reset.url:}") String resetUrl) {
        this.sender = sender;
        this.from = from;
        this.resetUrl = resetUrl != null ? resetUrl.trim() : "";
    }

    @Override
    public boolean available() {
        JavaMailSender mailSender = sender.getIfAvailable();
        if (mailSender == null) return false;
        if (mailSender instanceof JavaMailSenderImpl impl) {
            if (impl.getHost() == null || impl.getHost().isBlank()) return false;
            if (impl.getUsername() == null || impl.getUsername().isBlank()) return false;
        }
        return !from.isBlank() && (resetUrl.isBlank() || resetUrl.startsWith("http://") || resetUrl.startsWith("https://"));
    }

    @Async("mailExecutor")
    @Override
    public CompletableFuture<Void> send(String email, String token) {
        JavaMailSender mailSender = sender.getIfAvailable();
        if (mailSender == null || !available()) {
            return CompletableFuture.failedFuture(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        }
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject("SmartCattle - Password reset");

        StringBuilder body = new StringBuilder();
        if (!resetUrl.isBlank()) {
            body.append("Reset your password using this single-use link (valid for 15 minutes):\n")
                .append(resetUrl).append("#token=").append(token)
                .append("\n\nOr use this reset token directly:\n").append(token);
        } else {
            body.append("Your single-use password reset token (valid for 15 minutes) is:\n").append(token);
        }
        body.append("\n\nIf you did not request this, please ignore this email.");

        message.setText(body.toString());
        try {
            mailSender.send(message);
            log.info("Password reset email successfully sent to {}", email);
            return CompletableFuture.completedFuture(null);
        } catch (Exception ex) {
            log.error("Failed to send password reset email to {}: {}", email, ex.getMessage());
            return CompletableFuture.failedFuture(
                new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Password reset email delivery failed"));
        }
    }
}
