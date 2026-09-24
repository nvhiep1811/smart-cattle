package com.smartcattle.core_service.integration.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** Verifies the payment-webhook BODY signature before any database write. */
public final class PayOsWebhookVerifier {
    private static final Logger log = LoggerFactory.getLogger(PayOsWebhookVerifier.class);
    private static final long MAX_SAFE_INTEGER = 9007199254740991L;
    private final String checksumKey;

    public PayOsWebhookVerifier(String checksumKey) {
        if (checksumKey == null || checksumKey.isBlank()) {
            throw new IllegalArgumentException("Invalid payOS webhook verifier configuration");
        }
        this.checksumKey = checksumKey;
    }

    public PayOsWebhook verify(JsonNode root) {
        if (root == null || !root.isObject())
            throw invalid("Root payload must be a JSON object");
        JsonNode data = root.get("data");
        String envelopeCode = text(root, "code");
        String signature = text(root, "signature");
        if (data == null || !data.isObject() || !signature.matches("[0-9a-fA-F]{64}")) {
            throw invalid("Missing data object or malformed signature format");
        }

        byte[] actual;
        try {
            actual = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException failure) {
            throw invalid("Signature is not a valid hex string");
        }

        String canonical = canonical(data);
        if (!MessageDigest.isEqual(actual, hmac(canonical))) {
            log.warn("payOS webhook signature verification failed");
            throw invalid("HMAC signature verification failed");
        }

        long orderCode = safePositive(data, "orderCode");
        long amount = safePositive(data, "amount");
        String currency = boundedText(data, "currency", 3);
        String paymentLinkId = optionalText(data, "paymentLinkId", 128);
        String reference = optionalText(data, "reference", 128);
        String providerCode = boundedText(data, "code", 32);
        if (!"00".equals(envelopeCode))
            throw invalid("Unexpected envelope code: " + envelopeCode);
        JsonNode success = root.get("success");
        if (success != null && !success.isNull() && !success.isBoolean()) {
            throw invalid("Field success must be a boolean");
        }
        boolean signedSuccess = "00".equals(providerCode);
        String transactionDateTime = optionalText(data, "transactionDateTime", 64);
        String eventHash = HexFormat.of().formatHex(sha256(canonical + "|" + signature.toLowerCase()));
        return new PayOsWebhook(orderCode, amount, currency, paymentLinkId == null ? "" : paymentLinkId,
                reference == null ? "" : reference, providerCode,
                signedSuccess, transactionDateTime, eventHash);
    }

    private String canonical(JsonNode data) {
        List<String> names = new ArrayList<>(data.propertyNames());
        names.sort(Comparator.naturalOrder());
        return names.stream()
                .map(name -> name + "=" + scalar(data.get(name)))
                .collect(Collectors.joining("&"));
    }

    private String scalar(JsonNode value) {
        if (value == null || value.isNull())
            return "";
        if (!(value.isString() || value.isIntegralNumber() || value.isFloatingPointNumber() || value.isBoolean())) {
            throw invalid("Non-scalar JSON node encountered in data");
        }
        return value.asString();
    }

    private long safePositive(JsonNode data, String field) {
        JsonNode value = data.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalid("Field " + field + " is not an integral number");
        }
        long result = value.longValue();
        if (result <= 0 || result > MAX_SAFE_INTEGER)
            throw invalid("Field " + field + " is out of positive range");
        return result;
    }

    private String boundedText(JsonNode node, String field, int maxLength) {
        String value = optionalText(node, field, maxLength);
        if (value == null || value.isBlank())
            throw invalid("Field " + field + " is required and cannot be blank");
        return value;
    }

    private String optionalText(JsonNode node, String field, int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull())
            return null;
        if (!value.isString() || value.stringValue().length() > maxLength) {
            throw invalid("Field " + field + " exceeds max length or is not a string");
        }
        return value.stringValue();
    }

    private byte[] hmac(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(checksumKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot verify payOS webhook", failure);
        }
    }

    private byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot fingerprint payOS webhook", failure);
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString() || value.stringValue().isBlank()) {
            throw invalid("Field " + field + " is required");
        }
        return value.stringValue();
    }

    private IllegalArgumentException invalid(String reason) {
        log.warn("Invalid payOS webhook: {}", reason);
        return new IllegalArgumentException("Invalid payOS webhook");
    }
}
