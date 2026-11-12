package com.smartcattle.core_service.integration.push;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Provider acceptance/receipt is not device delivery or user read. No business operation is retried here. */
public interface PushSender extends AutoCloseable {
    enum Outcome { ACCEPTED, RETRY, REJECTED, EXPIRED }
    enum Failure { NONE, TEMPORARY, MESSAGE_RATE_EXCEEDED, INVALID_RESPONSE, UNAUTHORIZED, INVALID_PAYLOAD, DEVICE_NOT_REGISTERED, MESSAGE_TOO_BIG, INVALID_CREDENTIALS, EXPIRED }
    record Message(UUID id, UUID eventId, String token, Locale locale, Instant expiresAt) {
        @Override public String toString() {
            return "Message[id="+id+", eventId="+eventId+", token=[REDACTED], locale="+locale+", expiresAt="+expiresAt+"]";
        }
    }
    record Ticket(UUID messageId, Outcome outcome, String receiptId, Failure failure) { }
    record Receipt(String receiptId, Outcome outcome, Failure failure) { }
    List<Ticket> send(List<Message> messages);
    Map<String, Receipt> receipts(Set<String> ids);
    @Override void close();
}
