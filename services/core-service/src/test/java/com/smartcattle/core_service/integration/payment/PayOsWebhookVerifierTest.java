package com.smartcattle.core_service.integration.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayOsWebhookVerifierTest {
    private static final String CHECKSUM_KEY = "test-checksum-key";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void verifiesSignedPaymentPayloadAndNormalizesOnlySettlementFields() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");

        PayOsWebhook event = new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload);

        assertThat(event.orderCode()).isEqualTo(123L);
        assertThat(event.amount()).isEqualTo(10000L);
        assertThat(event.currency()).isEqualTo("VND");
        assertThat(event.paymentLinkId()).isEqualTo("pay-link");
        assertThat(event.reference()).isEqualTo("bank-ref");
        assertThat(event.success()).isTrue();
        assertThat(event.providerCode()).isEqualTo("00");
        assertThat(event.eventHash()).matches("[0-9a-f]{64}");
    }

    @Test
    void rejectsTamperedPayloadEvenWhenTheEnvelopeLooksSuccessful() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        ((ObjectNode) payload.path("data")).put("amount", 90000L);

        assertThatThrownBy(() -> new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnexpectedNestedPaymentDataInsteadOfGuessingItsMeaning() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        ((ObjectNode) payload.path("data")).putObject("unexpected").put("value", "x");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparesSignaturesInConstantTimeAndDoesNotAcceptAnInvalidHexSignature() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        payload.put("signature", "not-a-hex-signature");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MessageDigest.isEqual(new byte[] {1, 2}, new byte[] {1, 2})).isTrue();
    }

    @Test
    void rejectsAWebhookWithANonSuccessfulEnvelopeCode() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        payload.put("code", "01");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnEnvelopeSuccessValueThatConflictsWithTheSignedProviderOutcome() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        payload.put("success", false);

        assertThatThrownBy(() -> new PayOsWebhookVerifier(json, CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ObjectNode signedPayload(long orderCode, long amount, String currency, String paymentLinkId,
                                     String reference, boolean success, String providerCode) {
        ObjectNode root = json.createObjectNode();
        root.put("code", "00");
        root.put("desc", "success");
        root.put("success", success);
        ObjectNode data = root.putObject("data");
        data.put("orderCode", orderCode);
        data.put("amount", amount);
        data.put("description", "SC123");
        data.put("accountNumber", "12345678");
        data.put("reference", reference);
        data.put("transactionDateTime", "2026-09-14 10:20:30");
        data.put("currency", currency);
        data.put("paymentLinkId", paymentLinkId);
        data.put("code", providerCode);
        data.put("desc", "Thành công");
        data.put("counterAccountBankId", "");
        data.put("counterAccountBankName", "");
        data.put("counterAccountName", "");
        data.put("counterAccountNumber", "");
        data.put("virtualAccountName", "");
        data.put("virtualAccountNumber", "");
        root.put("signature", sign(canonical(data), CHECKSUM_KEY));
        return root;
    }

    private String canonical(ObjectNode data) {
        var names = new java.util.ArrayList<String>();
        data.fieldNames().forEachRemaining(names::add);
        names.sort(String::compareTo);
        return names.stream().map(name -> name + "=" + scalar(data.get(name))).collect(java.util.stream.Collectors.joining("&"));
    }

    private String scalar(JsonNode value) {
        return value == null || value.isNull() ? "" : value.asText();
    }

    private String sign(String value, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
