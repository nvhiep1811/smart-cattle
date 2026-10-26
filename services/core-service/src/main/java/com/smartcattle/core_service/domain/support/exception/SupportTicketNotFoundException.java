package com.smartcattle.core_service.domain.support.exception;

public class SupportTicketNotFoundException extends RuntimeException {
    public SupportTicketNotFoundException() {
        super("Support ticket not found");
    }
}
