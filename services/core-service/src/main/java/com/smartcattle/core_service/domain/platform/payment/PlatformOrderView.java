package com.smartcattle.core_service.domain.platform.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * One subscription order as the console lists it. {@code orderCode} is the payment provider's order code (null before
 * dispatch); {@code amountVnd} what the farm is asked to pay (the payable amount, else the offered plan price);
 * {@code state} folds the order status for reading: APPLIED once its settlement was applied (or credit covered it),
 * else the stored status (PREPARED, CREATING, PENDING, RECONCILIATION_REQUIRED, EXPIRED, PAYMENT_RESOLVED).
 */
public record PlatformOrderView(UUID id, Long orderCode, UUID farmId, String farmName, String planName,
        String operation, long amountVnd, String state, Instant createdAt, Instant appliedAt) { }
