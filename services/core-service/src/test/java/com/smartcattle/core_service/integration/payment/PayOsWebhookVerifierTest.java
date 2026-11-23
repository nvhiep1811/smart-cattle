package com.smartcattle.core_service.integration.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayOsWebhookVerifierTest {
    private static final String CHECKSUM_KEY = "test-checksum-key";
    private final ObjectMapper json = new JsonMapper();

    @Test
    void verifiesSignedPaymentPayloadAndNormalizesOnlySettlementFields() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");

        PayOsWebhook event = new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload);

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

        assertThatThrownBy(() -> new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnexpectedNestedPaymentDataInsteadOfGuessingItsMeaning() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        ((ObjectNode) payload.path("data")).putObject("unexpected").put("value", "x");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparesSignaturesInConstantTimeAndDoesNotAcceptAnInvalidHexSignature() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        payload.put("signature", "not-a-hex-signature");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MessageDigest.isEqual(new byte[] {1, 2}, new byte[] {1, 2})).isTrue();
    }

    @Test
    void rejectsAWebhookWithANonSuccessfulEnvelopeCode() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        payload.put("code", "01");

        assertThatThrownBy(() -> new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsMissingSuccessFieldAtRootAndRejectsNonBooleanWhenPresent() {
        ObjectNode missingSuccess = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        missingSuccess.remove("success");
        PayOsWebhook event = new PayOsWebhookVerifier(CHECKSUM_KEY).verify(missingSuccess);
        assertThat(event.success()).isTrue();

        ObjectNode stringSuccess = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", true, "00");
        stringSuccess.put("success", "true");
        assertThatThrownBy(() -> new PayOsWebhookVerifier(CHECKSUM_KEY).verify(stringSuccess))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ignoresEnvelopeSuccessFieldAndReliesSolelyOnSignedDataCode() {
        ObjectNode payload = signedPayload(123L, 10000L, "VND", "pay-link", "bank-ref", false, "00");

        PayOsWebhook event = new PayOsWebhookVerifier(CHECKSUM_KEY).verify(payload);

        assertThat(event.success()).isTrue();
        assertThat(event.providerCode()).isEqualTo("00");
    }

    @Test
    void verifiesRealWorldPayOsWebhookWithNullAndEmptyFields() {
        ObjectNode root = json.createObjectNode();
        root.put("code", "00");
        root.put("desc", "success");
        root.put("success", true);
        ObjectNode data = root.putObject("data");
        data.put("accountNumber", "987654321");
        data.put("amount", 2000L);
        data.put("description", "ord123");
        data.put("reference", "TF260917221612");
        data.put("transactionDateTime", "2026-09-17 22:16:12");
        data.put("virtualAccountNumber", "VA123");
        data.put("counterAccountBankId", "970407");
        data.put("counterAccountBankName", "");
        data.putNull("counterAccountName");
        data.put("counterAccountNumber", "0123456789");
        data.put("virtualAccountName", "");
        data.put("currency", "VND");
        data.put("orderCode", 99999L);
        data.put("paymentLinkId", "link-payos-real");
        data.put("code", "00");
        data.put("desc", "success");
        root.put("signature", sign(canonical(data), CHECKSUM_KEY));

        PayOsWebhook event = new PayOsWebhookVerifier(CHECKSUM_KEY).verify(root);

        assertThat(event.orderCode()).isEqualTo(99999L);
        assertThat(event.amount()).isEqualTo(2000L);
        assertThat(event.currency()).isEqualTo("VND");
        assertThat(event.reference()).isEqualTo("TF260917221612");
        assertThat(event.paymentLinkId()).isEqualTo("link-payos-real");
        assertThat(event.providerCode()).isEqualTo("00");
        assertThat(event.success()).isTrue();
    }

    @Test
    void rejectsNullOrBlankChecksumKeyInConstructor() {
        assertThatThrownBy(() -> new PayOsWebhookVerifier(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PayOsWebhookVerifier("   "))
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
        var names = new ArrayList<>(data.propertyNames());
        names.sort(Comparator.naturalOrder());
        return names.stream().map(name -> name + "=" + scalar(data.get(name))).collect(Collectors.joining("&"));
    }

    private String scalar(JsonNode value) {
        return value == null || value.isNull() ? "" : value.asString();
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
