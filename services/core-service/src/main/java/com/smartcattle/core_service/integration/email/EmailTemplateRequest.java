package com.smartcattle.core_service.integration.email;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;

public record EmailTemplateRequest(EmailTemplate template, String recipient, Locale locale,
                                   Map<String, String> variables, Map<String, String> secretVariables,
                                   Instant expiresAt) {
    public EmailTemplateRequest {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        secretVariables = secretVariables == null ? Map.of() : Map.copyOf(secretVariables);
    }

    @Override
    public String toString() {
        return "EmailTemplateRequest[template=" + template + ", redacted]";
    }
}
