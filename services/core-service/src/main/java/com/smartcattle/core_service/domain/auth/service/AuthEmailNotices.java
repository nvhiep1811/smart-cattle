package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.integration.email.EmailPostCommitPublisher;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class AuthEmailNotices {
    private final EmailPostCommitPublisher publisher;
    private final EmailProperties properties;

    public void passwordReset(User user) {
        if (user.getEmail() == null) return;
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                user.getEmail(), Locale.forLanguageTag(properties.defaultLocale()),
                Map.of("supportUrl", supportUrl()), Map.of(), null);
        publisher.publish("auth:password-reset:" + UUID.randomUUID(), request);
    }

    public void securityEvent(User user, String eventKind) {
        if (!user.isEmailVerified() || user.getEmail() == null) return;
        if (!Set.of("PASSWORD_CHANGED", "PASSKEY_ADDED", "PASSKEY_REMOVED").contains(eventKind))
            throw new IllegalArgumentException("Unsupported security email event");
        boolean english = "en".equals(properties.defaultLocale());
        String event = switch (eventKind) {
            case "PASSWORD_CHANGED" -> english ? "Password changed" : "Mật khẩu đã thay đổi";
            case "PASSKEY_ADDED" -> english ? "Passkey added" : "Đã thêm Passkey";
            default -> english ? "Passkey removed" : "Đã xóa Passkey";
        };
        EmailTemplateRequest request = new EmailTemplateRequest(EmailTemplate.SECURITY_EVENT_NOTICE,
                user.getEmail(), Locale.forLanguageTag(properties.defaultLocale()),
                Map.of("event", event, "supportUrl", supportUrl()), Map.of(), null);
        publisher.publish("auth:security:" + eventKind + ":" + UUID.randomUUID(), request);
    }

    private String supportUrl() {
        return properties.supportTo().isBlank()
                ? properties.publicWebOrigin() + "/support" : "mailto:" + properties.supportTo();
    }
}
