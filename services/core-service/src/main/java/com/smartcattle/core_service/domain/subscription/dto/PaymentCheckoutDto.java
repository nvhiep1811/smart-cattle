package com.smartcattle.core_service.domain.subscription.dto;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

public record PaymentCheckoutDto(UUID orderId, long amount, String currency, String status,
                                 Instant expiresAt, URI checkoutUrl, String qrCode,
                                 String providerStatus, String settlementStatus,
                                 Instant settlementAppliedAt) {
    public PaymentCheckoutDto(UUID orderId, long amount, String currency, String status,
            Instant expiresAt, URI checkoutUrl, String qrCode, String providerStatus) {
        this(orderId, amount, currency, status, expiresAt, checkoutUrl, qrCode, providerStatus, null, null);
    }
}
