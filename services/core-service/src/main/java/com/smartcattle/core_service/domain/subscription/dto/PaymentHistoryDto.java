package com.smartcattle.core_service.domain.subscription.dto;

import java.time.Instant;
import java.util.UUID;

/** Financial evidence, not a cash/revenue total. Reference is local, never provider/operator material. */
public record PaymentHistoryDto(String id, Kind kind, Status status, String resolutionState,
        Instant recordedAt, long amount, String currency, UUID orderId, UUID planId, Long planVersion,
        String planCode, String planName, String operation, String reference) {
    public enum Kind {
        PROVIDER_PAYMENT, MANUAL_REFUND, CREDIT_CONVERSION, CREDIT_CHARGE, CREDIT_REVERSAL,
        CREDIT_DELAY, CREDIT_PAID_RESOLUTION
    }
    public enum Status { UNMATCHED, REJECTED, VERIFIED, APPLIED, REQUIRES_RECONCILIATION, RECORDED }
}
