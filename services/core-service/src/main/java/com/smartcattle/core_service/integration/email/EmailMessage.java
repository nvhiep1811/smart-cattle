package com.smartcattle.core_service.integration.email;

public record EmailMessage(String recipient, String subject, String body) {
    @Override
    public String toString() {
        return "EmailMessage[redacted]";
    }
}
