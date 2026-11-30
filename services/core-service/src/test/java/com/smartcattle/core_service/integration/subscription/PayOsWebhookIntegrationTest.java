package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.controller.PayOsWebhookController;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.payos.enabled=true",
        "app.payos.client-id=test-client-id",
        "app.payos.api-key=test-api-key",
        "app.payos.checksum-key=test-checksum-key",
        "app.payos.cancel-url=https://farm.smartcattle.vn/cancel",
        "app.payos.return-url=https://farm.smartcattle.vn/return",
        "app.payos.channel=payos-test",
        "app.payos.webhook.max-body-bytes=1024"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class PayOsWebhookIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private static final String CHECKSUM_KEY = "test-checksum-key";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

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
    void verifiedWebhookForDispatchedOrderAppliesSettlementImmediately() throws Exception {
        UUID farmId = UUID.randomUUID();
        UUID planId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        long orderCode = 880001L;
        String username = "wh_" + UUID.randomUUID();
        UUID ownerId = users.saveAndFlush(User.builder()
                .username(username).email(username + "@example.test").password("unused").build()).getId();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Webhook test farm')", farmId);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farmId, ownerId);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Pro',50000,'VND',1,'ACTIVE')",
                planId, "WH_" + planId);
        EntitlementTestFixtures.configure(jdbc, planId);
        String policySnapshot = jdbc.queryForObject(
                "SELECT entitlement_policy::text FROM service_plans WHERE id=?", String.class, planId);
        String offerJson = """
                {"id":"%s","code":"WH_%s","name":"Pro","price":50000,"currency":"VND","billingPeriodMonths":1,"defaultPlan":false,"features":[],"limits":{},"version":0}
                """.formatted(planId, planId);
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,
                    status,created_at,expires_at,entitlement_policy_snapshot,entitlement_policy_revision,entitlement_policy_origin,
                    provider_order_code,provider_channel,dispatch_token,dispatched_at,provider_request,provider_link)
                VALUES (?,?,?,?,?,0,'PURCHASE',?::jsonb,'PENDING',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + interval '15 minutes',
                    ?::jsonb,1,'EXPLICIT',?,'payos-test',?,CURRENT_TIMESTAMP,
                    ?::jsonb,?::jsonb)
                """, orderId, farmId, ownerId, "wh-key-" + orderId, planId, offerJson, policySnapshot,
                orderCode, UUID.randomUUID(),
                "{\"orderCode\":" + orderCode + ",\"amount\":50000}",
                "{\"orderCode\":" + orderCode + ",\"amount\":50000,\"paymentLinkId\":\"link-eager-1\"}");

        ObjectNode payload = signedPayload(orderCode, 50000L, "VND", "link-eager-1", "ref-eager-1", true, "00");
        mvc.perform(post("/webhooks/payos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject(
                "SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, orderId)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject(
                "SELECT settlement_applied_at IS NOT NULL FROM subscription_orders WHERE id=?",
                Boolean.class, orderId)).isTrue();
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

    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/%70ayos", "/%77ebhooks/payos", "/webhooks/pa%79os"})
    void validEncodedWebhookReachesPublicMvcHandlerWithoutAuthentication(String path) throws Exception {
        ObjectNode payload = signedPayload(99993L, 50000L, "VND", "link-encoded", "ref-encoded", true, "00");

        mvc.perform(post(URI.create("/api/v1" + path))
                .contextPath("/api/v1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()))
                .andExpect(status().isOk())
                .andExpect(handler().handlerType(PayOsWebhookController.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/%70ayos", "/%77ebhooks/payos", "/webhooks/pa%79os"})
    void oversizedEncodedWebhookIsRejectedBeforeMvcParsing(String path) throws Exception {
        ObjectNode payload = signedPayload(99994L, 50000L, "VND", "link-oversized", "ref-oversized", true, "00");
        // Envelope padding leaves the signed payment data valid: a missed limit reaches the real handler.
        payload.put("desc", "x".repeat(1025));

        mvc.perform(post(URI.create("/api/v1" + path))
                .contextPath("/api/v1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.toString()))
                .andExpect(status().isContentTooLarge())
                .andExpect(result -> assertThat(result.getHandler()).isNull());
    }

    @Test
    void oversizedEncodedChunkedWebhookIsRejectedBeforeMvcParsing() throws Exception {
        ObjectNode payload = signedPayload(99995L, 50000L, "VND", "link-chunked", "ref-chunked", true, "00");
        payload.put("desc", "x".repeat(1025));

        mvc.perform(servletContext -> {
            var request = new MockHttpServletRequest(servletContext, "POST", "/api/v1/webhooks/%70ayos") {
                @Override public int getContentLength() { return -1; }
                @Override public long getContentLengthLong() { return -1; }
            };
            request.setContextPath("/api/v1");
            request.addHeader("Transfer-Encoding", "chunked");
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.setContent(payload.toString().getBytes(StandardCharsets.UTF_8));
            return request;
        }).andExpect(status().isContentTooLarge())
                .andExpect(result -> assertThat(result.getHandler()).isNull());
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
