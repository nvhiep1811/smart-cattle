package com.smartcattle.core_service.domain.support.spi;

import java.util.UUID;

/** Customer actions published in the same transaction as the support command. */
public interface SupportNotices {
    void ticketCreated(UUID ticketId, UUID farmId, String title);
    void ticketReplied(UUID ticketId, UUID farmId, String content);
    void ticketReopened(UUID ticketId, UUID farmId, String reason);
    void ticketAccepted(UUID ticketId, UUID farmId, Integer rating);
    void conversationMessage(UUID conversationId, UUID farmId, String content);
}
