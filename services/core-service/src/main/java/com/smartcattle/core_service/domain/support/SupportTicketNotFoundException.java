package com.smartcattle.core_service.domain.support;

public class SupportTicketNotFoundException extends RuntimeException {
    public SupportTicketNotFoundException() {
        super("Support ticket not found");
    }
}
