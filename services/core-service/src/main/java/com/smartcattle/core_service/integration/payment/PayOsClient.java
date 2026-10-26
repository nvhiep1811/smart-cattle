package com.smartcattle.core_service.integration.payment;

import java.net.URI;
import java.time.Instant;

/** Internal transport boundary, not a payment settlement authority. */
public interface PayOsClient {
    PaymentLink create(CreateLink request);

    record CreateLink(long orderCode, long amount, String description, URI cancelUrl, URI returnUrl, Instant expiresAt) { }
    record PaymentLink(long orderCode, long amount, String paymentLinkId, URI checkoutUrl, String qrCode) { }
}
