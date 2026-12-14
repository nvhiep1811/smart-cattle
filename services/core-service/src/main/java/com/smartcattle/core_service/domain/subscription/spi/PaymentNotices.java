package com.smartcattle.core_service.domain.subscription.spi;

import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import java.util.UUID;

/** Called inside the transaction that records a payment or applies a settlement. */
public interface PaymentNotices {
    void planApplied(Operation operation, UUID settlementId, UUID farmId, String planName, long amount, String currency);
    void paymentNeedsReview(UUID paymentEventId, UUID farmId, long amount, String currency);
}
