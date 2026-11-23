package com.smartcattle.core_service.domain.subscription.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.net.URI;
import java.time.Instant;
import java.util.List;

/** VND link-payment boundary. Field names retain compatibility with existing persisted intents. */
public final class PaymentProviderDtos {
    private PaymentProviderDtos() { }

    public record CreateLink(long orderCode, long amount, String description, URI cancelUrl,
                             URI returnUrl, Instant expiresAt) { }
    public record PaymentLink(long orderCode, long amount, String paymentLinkId, URI checkoutUrl, String qrCode) { }
    /** Individual transfer facts carried only by the trusted provider lookup boundary. */
    public record ObservedTransfer(long amount, String reference, String transactionDateTime) { }
    public record Observation(long orderCode, long amount, String paymentLinkId, String status,
                              long amountPaid, long amountRemaining, String reference,
                              @JsonIgnore List<ObservedTransfer> transfers) {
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
    /** Internal provider-verified evidence, never a public input contract or a client authority claim. */
    public record VerifiedPaymentEvent(long orderCode, long amount, String currency, String paymentLinkId,
                                       String reference, String providerCode, boolean success,
                                       String transactionDateTime, String eventHash) { }
}
