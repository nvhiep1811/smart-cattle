package com.smartcattle.core_service.integration.email;

public interface EmailSender {
    boolean available();

    void send(EmailMessage message);
}
