package com.smartcattle.core_service.integration.payment;

/** Read-only provider observation; never authorizes settlement or a new create attempt. */
public interface PayOsQueryClient {
    Observation lookup(long orderCode, long expectedAmount);

    record Observation(long orderCode, long amount, String paymentLinkId, String status,
                       long amountPaid, long amountRemaining, String reference) {
        public Observation(long orderCode, long amount, String paymentLinkId, String status,
                           long amountPaid, long amountRemaining) {
            this(orderCode, amount, paymentLinkId, status, amountPaid, amountRemaining, null);
        }
    }
}
