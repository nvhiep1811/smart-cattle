package com.smartcattle.core_service.integration.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Verifies the payment-webhook BODY signature before any database write. */
public final class PayOsWebhookVerifier {
    private static final long MAX_SAFE_INTEGER = 9007199254740991L;
    private final ObjectMapper json;
    private final String checksumKey;

    public PayOsWebhookVerifier(ObjectMapper json, String checksumKey) {
        if (json == null || checksumKey == null || checksumKey.isBlank()) {
            throw new IllegalArgumentException("Invalid payOS webhook verifier configuration");
        }
        this.json = json;
        this.checksumKey = checksumKey;
    }

    public PayOsWebhook verify(JsonNode root) {
        if (root == null || !root.isObject()) throw invalid();
        JsonNode data = root.get("data");
        String envelopeCode = text(root, "code");
        String signature = text(root, "signature");
        if (data == null || !data.isObject() || !signature.matches("[0-9a-fA-F]{64}")) throw invalid();

        String canonical = canonical(data);
        byte[] actual;
        try {
            actual = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException failure) {
            throw invalid();
        }
        if (!MessageDigest.isEqual(actual, hmac(canonical))) throw invalid();

        long orderCode = safePositive(data, "orderCode");
        long amount = safePositive(data, "amount");
        String currency = boundedText(data, "currency", 3);
        String paymentLinkId = boundedText(data, "paymentLinkId", 128);
        String reference = boundedText(data, "reference", 128);
        String providerCode = boundedText(data, "code", 32);
        if (!"00".equals(envelopeCode)) throw invalid();
        boolean signedSuccess = "00".equals(providerCode);
        JsonNode success = root.get("success");
        if (success == null || !success.isBoolean() || success.booleanValue() != signedSuccess) throw invalid();
        String transactionDateTime = optionalText(data, "transactionDateTime", 64);
        String eventHash = HexFormat.of().formatHex(sha256(canonical + "|" + signature.toLowerCase()));
        return new PayOsWebhook(orderCode, amount, currency, paymentLinkId, reference, providerCode,
                signedSuccess, transactionDateTime, eventHash);
    }

    private String canonical(JsonNode data) {
        List<String> names = new ArrayList<>();
        data.fieldNames().forEachRemaining(names::add);
        names.sort(String::compareTo);
        return names.stream().map(name -> name + "=" + scalar(data.get(name))).collect(Collectors.joining("&"));
    }

    private String scalar(JsonNode value) {
        if (value == null || value.isNull()) return "";
        if (!(value.isTextual() || value.isIntegralNumber() || value.isFloatingPointNumber() || value.isBoolean())) {
            throw invalid();
        }
        return value.asText();
    }

    private long safePositive(JsonNode data, String field) {
        JsonNode value = data.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) throw invalid();
        long result = value.longValue();
        if (result <= 0 || result > MAX_SAFE_INTEGER) throw invalid();
        return result;
    }

    private String boundedText(JsonNode node, String field, int maxLength) {
        String value = optionalText(node, field, maxLength);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }

    private String optionalText(JsonNode node, String field, int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().length() > maxLength) throw invalid();
        return value.textValue();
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
        if (value == null || !value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid payOS webhook");
    }
}
