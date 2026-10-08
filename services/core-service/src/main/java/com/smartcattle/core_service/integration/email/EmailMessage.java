package com.smartcattle.core_service.integration.email;

public record EmailMessage(String recipient, String subject, String body, String htmlBody) {
    public EmailMessage(String recipient, String subject, String body) {
        this(recipient, subject, body, "");
    }

    @Override
    public String toString() {
        return "EmailMessage[redacted]";
    }
}
