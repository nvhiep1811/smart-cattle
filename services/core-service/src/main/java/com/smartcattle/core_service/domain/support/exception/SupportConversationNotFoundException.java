package com.smartcattle.core_service.domain.support.exception;

public class SupportConversationNotFoundException extends RuntimeException {
    public SupportConversationNotFoundException() {
        super("Support conversation not found");
    }
}
