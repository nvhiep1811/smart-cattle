package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EmailOutboxService {
    private final EmailOutboxRepository repository;
    private final EmailOutboxPayloadCipher cipher;
    private final EmailTemplateRenderer renderer;
    private final EmailProperties properties;
    private final JsonMapper json;
    private final EmailRecipientLocales recipientLocales;

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(String idempotencyKey, EmailTemplateRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
            throw new IllegalArgumentException("Invalid email idempotency key");
        }
        // The recipient's own choice in the apps wins; otherwise the caller's (e.g. the signup page) or the default.
        Locale locale = recipientLocales.of(request.recipient()).orElseGet(() -> request.locale() == null
                ? Locale.forLanguageTag(properties.defaultLocale()) : request.locale());
        EmailTemplateRequest normalized = new EmailTemplateRequest(request.template(), request.recipient(), locale,
                request.variables(), request.secretVariables(), request.expiresAt());
        renderer.render(normalized);
        Instant now = Instant.now();
        if (normalized.expiresAt() != null && !normalized.expiresAt().isAfter(now)) {
            throw new IllegalArgumentException("Expired email request");
        }
        String plainJson = json.writeValueAsString(normalized.variables());
        if (plainJson.length() > 8192) throw new IllegalArgumentException("Email variables too large");
        byte[] encrypted = normalized.secretVariables().isEmpty()
                ? null : cipher.encrypt(normalized.secretVariables());
        if (encrypted != null && encrypted.length > 8192) {
            throw new IllegalArgumentException("Secret email variables too large");
        }
        return repository.insert(idempotencyKey, normalized, plainJson, encrypted, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) return false;
        return repository.cancel(idempotencyKey, Instant.now());
    }
}
