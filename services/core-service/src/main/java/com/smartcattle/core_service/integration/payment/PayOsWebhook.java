package com.smartcattle.core_service.integration.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Normalized, signature-verified payment data. Sensitive account fields are intentionally omitted. */
public record PayOsWebhook(long orderCode, long amount, String currency, String paymentLinkId,
                           String reference, String providerCode, boolean success,
                           String transactionDateTime, String eventHash) {
    public static PayOsWebhook recovered(long orderCode, long amount, String paymentLinkId, String reference) {
        String fingerprint = HexFormat.of().formatHex(sha256(orderCode + "|" + amount + "|" + paymentLinkId + "|" + reference));
        return new PayOsWebhook(orderCode, amount, "VND", paymentLinkId, reference, "00", true, null, fingerprint);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot fingerprint recovered payOS payment", failure);
        }
    }
}
