package com.smartcattle.core_service.integration.payment;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/** Read-only provider observation; never authorizes settlement or a new create attempt. */
public interface PayOsQueryClient {
    Observation lookup(long orderCode, long expectedAmount);

    record Transfer(long amount, String reference, String transactionDateTime) { }

    record Observation(long orderCode, long amount, String paymentLinkId, String status,
                       long amountPaid, long amountRemaining, String reference, @JsonIgnore List<Transfer> transfers) {
        public Observation { transfers = transfers == null ? List.of() : List.copyOf(transfers); }
        public Observation(long orderCode, long amount, String paymentLinkId, String status,
                           long amountPaid, long amountRemaining, String reference) {
            this(orderCode, amount, paymentLinkId, status, amountPaid, amountRemaining, reference, List.of());
        }
        public Observation(long orderCode, long amount, String paymentLinkId, String status,
                           long amountPaid, long amountRemaining) {
            this(orderCode, amount, paymentLinkId, status, amountPaid, amountRemaining, null);
        }
    }
}
