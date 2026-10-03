package com.smartcattle.core_service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=payos_webhook_verify",
        "spring.jpa.properties.hibernate.default_schema=payos_webhook_verify",
        "spring.datasource.hikari.schema=payos_webhook_verify",
        "app.payos.enabled=true",
        "app.payos.client-id=test-client-id",
        "app.payos.api-key=test-api-key",
        "app.payos.checksum-key=test-checksum-key",
        "app.payos.cancel-url=https://farm.smartcattle.vn/cancel",
        "app.payos.return-url=https://farm.smartcattle.vn/return",
        "app.payos.channel=payos-test"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class PayOsWebhookIntegrationTest {
    private static final String CHECKSUM_KEY = "test-checksum-key";

    @Autowired
    private MockMvc mvc;

    private final JsonMapper json = new JsonMapper();

    @Test
    void receivesAndProcessesValidPayOsWebhookOverHttpWithJackson3() throws Exception {
        ObjectNode payload = signedPayload(99991L, 50000L, "VND", "link-123", "ref-123", true, "00");

        mvc.perform(post("/webhooks/payos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsTamperedPayOsWebhookOverHttp() throws Exception {
        ObjectNode payload = signedPayload(99992L, 50000L, "VND", "link-123", "ref-123", true, "00");
        ((ObjectNode) payload.path("data")).put("amount", 999999L);

        mvc.perform(post("/webhooks/payos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()))
                .andExpect(status().isBadRequest());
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
        data.put("transactionDateTime", "2026-09-17 10:20:30");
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
