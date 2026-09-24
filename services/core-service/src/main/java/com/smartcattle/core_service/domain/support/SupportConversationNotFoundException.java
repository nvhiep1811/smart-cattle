package com.smartcattle.core_service.domain.support;

public class SupportConversationNotFoundException extends RuntimeException {
    public SupportConversationNotFoundException() {
        super("Support conversation not found");
    }
}
