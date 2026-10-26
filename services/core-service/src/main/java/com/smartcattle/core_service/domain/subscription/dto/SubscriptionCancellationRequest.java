package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;

public record SubscriptionCancellationRequest(UUID subscriptionId, Instant expectedExpiresAt) {
    public SubscriptionCancellationRequest {
        if (subscriptionId == null || expectedExpiresAt == null) throw new AppException(ErrorCode.INVALID_INPUT);
    }

    public static SubscriptionCancellationRequest from(Map<String, Object> fields) {
        if (fields == null || fields.size() != 2 || !(fields.get("subscriptionId") instanceof String id)
                || !(fields.get("expectedExpiresAt") instanceof String expiry)) throw new AppException(ErrorCode.INVALID_INPUT);
        try {
            UUID parsed = UUID.fromString(id);
            if (!parsed.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException("Non-canonical UUID");
            return new SubscriptionCancellationRequest(parsed, Instant.parse(expiry));
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }
}
