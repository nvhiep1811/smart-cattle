package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=OFF", "app.activity.enabled=false",
        "app.payos.enabled=true", "app.payos.channel=payos-test",
        "app.payos.client-id=test-client-id", "app.payos.api-key=test-api-key", "app.payos.checksum-key=test-checksum-key",
        "app.payos.cancel-url=https://app.example/cancel", "app.payos.return-url=https://app.example/return",
        "app.email.outbox.delivery-enabled=false", "app.subscription.renewal.window-days=7"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerPlanChangeSettlementIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String STANDARD = """
            {"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"staffBase":3,"staffPerStep":1,"farms":3,
             "scanOn":true,"scanBase":0,"scanPerCow":1.5,"botOn":true,"botBase":0,"botPerCow":1,
             "fcrReport":true,"lotProfit":true,"stepCows":50}
            """;
    private static final long ANNUAL_PRICE = 3_490_000;
    private static final String LINK = "owner-purchase-test-link";

    @Autowired OwnerPlanTermRepository terms;
    @Autowired EntitlementResolver resolver;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @MockitoBean(name = "aiUsageClock") Clock accountClock;
    private Actor owner;
    private UUID target;
    private UUID basic;
    private UUID basis;
    private Instant oldEnd;

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @BeforeEach void fixtures() throws Exception {
        when(accountClock.instant()).thenAnswer(invocation -> Instant.now());
        when(accountClock.getZone()).thenReturn(ZoneOffset.UTC);
        owner = actor("FARM_OWNER");
        target = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,'Tiêu chuẩn',490000,'VND',12,'ACTIVE',?::jsonb,1)
                """, target, "OWNER_CHANGE_" + target, STANDARD);
        UUID purchase = orderId(prepare(owner, UUID.randomUUID().toString(), "PURCHASE", target, 0, 200));
        sendWebhook(dispatchOrder(owner, purchase, ANNUAL_PRICE));
        basis = jdbc.queryForObject("SELECT id FROM owner_plan_terms WHERE source_order_id=?", UUID.class, purchase);
        setOldEnd(2);
        basic = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,'Cơ bản',0,'VND',12,'ACTIVE',?::jsonb,1)
                """, basic, "OWNER_CHANGE_" + basic, """
                {"baseFeeVnd":0,"perCowVnd":10000,"freeCows":50,"staffBase":2,"staffPerStep":1,"farms":1,
                 "scanOn":true,"scanBase":0,"scanPerCow":1,"botOn":true,"botBase":0,"botPerCow":0.4,
                 "fcrReport":false,"lotProfit":false,"stepCows":50}
                """);
    }

    @Test void upgradeChargesTheDifferenceByRemainingDays() throws Exception {
        setOldEnd(353);
        when(accountClock.instant()).thenReturn(oldEnd.minus(353, ChronoUnit.DAYS));
        var before = jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", basis);
        quote(owner, target, 250).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("UPGRADE"))
                .andExpect(jsonPath("$.data.payableVnd").value(725_342))
                .andExpect(jsonPath("$.data.endsAt").value(oldEnd.toString()));
        assertThat(jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", basis)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE owner_user_id=?", Long.class, owner.user())).isEqualTo(1);
    }

    @Test void upgradeKeepsExpiryAndRaisesLimitsNow() throws Exception {
        setOldEnd(353);
        String key = UUID.randomUUID().toString();
        long amount = amount(prepare(owner, key, "CHANGE", target, 0, 250));
        assertThat(amount).isBetween(725_330L, 725_342L);
        UUID order = orderId(prepare(owner, key, "CHANGE", target, 0, 250));
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{staffBase}','4'),formula_revision=2 WHERE id=?", target);
        Ticket ticket = dispatchOrder(owner, order, amount);
        sendWebhook(ticket);
        sendWebhook(ticket);

        OwnerTerm newTerm = terms.effectiveAt(owner.user(), Instant.now()).orElseThrow();
        assertThat(newTerm.expiresAt()).isEqualTo(oldEnd);
        assertThat(newTerm.priceVnd()).isEqualByComparingTo("4240000");
        assertThat(newTerm.herdSize()).isEqualTo(250);
        assertThat(newTerm.snapshot().policyRevision()).isEqualTo(1);
        assertThat(resolver.resolve(owner.farm(), Instant.now()).snapshot()).isEqualTo(newTerm.snapshot());
        assertThat(jdbc.queryForObject("SELECT converted_at FROM owner_plan_terms WHERE id=?", Instant.class, basis))
                .isEqualTo(newTerm.effectiveAt());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?", Long.class, order)).isEqualTo(1);
        UUID event = jdbc.queryForObject("SELECT payment_event_id FROM subscription_payment_settlements WHERE subscription_order_id=?",
                UUID.class, order);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notifications WHERE recipient_user_id=? AND event_code='SUBSCRIPTION_UPGRADED'
                """, Long.class, owner.user())).isEqualTo(1);
    }

    @Test void upgradeInLastWeekAllowedAndChargesAtLeastMinimum() throws Exception {
        setOldEnd(1);
        quote(owner, target, 250).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payableVnd").value(10_000));
        long amount = amount(prepare(owner, UUID.randomUUID().toString(), "CHANGE", target, 0, 250));
        assertThat(amount).isEqualTo(10_000);
    }

    @Test void upgradeAfterPaidRenewalKeepsSuccessor() throws Exception {
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200));
        sendWebhook(dispatchOrder(owner, renewal, ANNUAL_PRICE));
        var successor = jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE source_order_id=?", renewal);
        quote(owner, target, 250).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextTerm.planId").value(target.toString()))
                .andExpect(jsonPath("$.data.nextTerm.cows").value(200))
                .andExpect(jsonPath("$.data.nextTerm.startsAt").value(oldEnd.toString()));
        String key = UUID.randomUUID().toString();
        long price = amount(prepare(owner, key, "CHANGE", target, 0, 250));
        UUID upgrade = orderId(prepare(owner, key, "CHANGE", target, 0, 250));
        sendWebhook(dispatchOrder(owner, upgrade, price));

        assertThat(jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE source_order_id=?", renewal)).isEqualTo(successor);
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.cows").value(250))
                .andExpect(jsonPath("$.data.nextTerm.cows").value(200))
                .andExpect(jsonPath("$.data.nextTerm.priceVnd").value(ANNUAL_PRICE));
    }

    @Test void cancelScheduledDowngradeAndUnblockUpgrade() throws Exception {
        schedule(basic, 200).andExpect(status().isOk());
        scheduled().andExpect(status().isOk()).andExpect(jsonPath("$.data.cows").value(200));
        prepare(owner, UUID.randomUUID().toString(), "CHANGE", target, 0, 250)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SUBSCRIPTION_STATE_CHANGED"));
        mvc.perform(delete("/account/scheduled-change").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm())).andExpect(status().isOk());
        scheduled().andExpect(status().isOk()).andExpect(jsonPath("$.data").doesNotExist());
        orderId(prepare(owner, UUID.randomUUID().toString(), "CHANGE", target, 0, 250));
    }

    @Test void renewalFollowsScheduledDowngrade() throws Exception {
        schedule(basic, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliesAt").value(oldEnd.toString()));
        overview().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduledChange.planId").value(basic.toString()));
        quote(owner, target, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("RENEW"))
                .andExpect(jsonPath("$.data.plan.id").value(basic.toString()))
                .andExpect(jsonPath("$.data.payableVnd").value(1_500_000))
                .andExpect(jsonPath("$.data.renewalOpensAt").value(oldEnd.minus(7, ChronoUnit.DAYS).toString()));
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200).andExpect(status().isConflict());
        UUID order = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", basic, 0, 200));
        sendWebhook(dispatchOrder(owner, order, 1_500_000));
        assertThat(terms.effectiveAt(owner.user(), Instant.now()).orElseThrow().id()).isEqualTo(basis);
        OwnerTerm next = terms.effectiveAt(owner.user(), oldEnd).orElseThrow();
        assertThat(next.planId()).isEqualTo(basic);
        assertThat(next.priceVnd()).isEqualByComparingTo("1500000");
        scheduled().andExpect(status().isOk()).andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test void scheduledDowngradeNeverCreatesUnpaidTermAndCannotGoBelowUsage() throws Exception {
        schedule(basic, 200).andExpect(status().isOk());
        additional(owner, "ACTIVE", "ACTIVE");
        schedule(basic, 200).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.planId").isString());
        assertThat(terms.effectiveAt(owner.user(), oldEnd)).isEmpty();
        when(accountClock.instant()).thenReturn(oldEnd.plus(7, ChronoUnit.DAYS));
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.scheduledChange").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE owner_user_id=?", Long.class, owner.user()))
                .isEqualTo(1);
    }

    @Test void freeDowngradeIsInformationalAndCannotBeScheduled() throws Exception {
        quote(owner, basic, 50).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("DOWNGRADE"))
                .andExpect(jsonPath("$.data.payableVnd").value(0))
                .andExpect(jsonPath("$.data.returnsToFreeOnExpiry").value(true));
        schedule(basic, 50).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.planId").isString());
        scheduled().andExpect(status().isOk()).andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test void aScheduledTargetRepricedToZeroIsInformational() throws Exception {
        schedule(basic, 200).andExpect(status().isOk());
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{perCowVnd}','0') WHERE id=?", basic);
        quote(owner, target, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("DOWNGRADE"))
                .andExpect(jsonPath("$.data.returnsToFreeOnExpiry").value(true));
        prepare(owner, UUID.randomUUID().toString(), "RENEW", basic, 0, 200)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SERVICE_PLAN_NOT_PURCHASABLE"));
    }

    @Test void changedUsageAfterDispatchRequiresReconciliationBeforeApplyingADowngrade() throws Exception {
        schedule(basic, 200).andExpect(status().isOk());
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", basic, 0, 200));
        Ticket ticket = dispatchOrder(owner, renewal, 1_500_000);
        additional(owner, "ACTIVE", "ACTIVE");
        sendWebhook(ticket);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, renewal)).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(terms.effectiveAt(owner.user(), oldEnd)).isEmpty();
        scheduled().andExpect(status().isOk()).andExpect(jsonPath("$.data.planId").value(basic.toString()));
    }

    @Test void concurrentUpgradesAcrossTwoFarmsOpenOneOrder() throws Exception {
        Actor second = additional(owner, "ACTIVE", "ACTIVE");
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> concurrentPrepare(owner, ready, start));
            var other = executor.submit(() -> concurrentPrepare(second, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), other.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            start.countDown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE owner_user_id=? AND operation='CHANGE'",
                Long.class, owner.user())).isEqualTo(1);
    }

    private ResultActions schedule(UUID plan, int cows) throws Exception {
        return mvc.perform(put("/account/scheduled-change").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm()).contentType("application/json")
                .content("{\"planId\":\"%s\",\"cows\":%s}".formatted(plan, cows)));
    }

    private ResultActions scheduled() throws Exception {
        return mvc.perform(get("/account/scheduled-change").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm()));
    }

    private ResultActions quote(Actor actor, UUID plan, int cows) throws Exception {
        return mvc.perform(post("/account/quote").header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .contentType("application/json").content("{\"planId\":\"%s\",\"cows\":%s}".formatted(plan, cows)));
    }

    private ResultActions overview() throws Exception {
        return mvc.perform(get("/account/overview").header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm()));
    }

    private long amount(ResultActions result) throws Exception {
        return data(result.andExpect(status().isOk())).path("offer").path("price").asLong();
    }

    private int concurrentPrepare(Actor actor, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return prepare(actor, UUID.randomUUID().toString(), "CHANGE", target, 0, 250).andReturn().getResponse().getStatus();
    }

    private void setOldEnd(int daysFromNow) {
        oldEnd = Instant.now().plus(daysFromNow, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("UPDATE owner_plan_terms SET effective_at=?,expires_at=? WHERE id=?",
                Timestamp.from(oldEnd.atOffset(ZoneOffset.UTC).minusMonths(12).toInstant()), Timestamp.from(oldEnd), basis);
    }

    private UUID orderId(ResultActions result) throws Exception {
        return UUID.fromString(data(result.andExpect(status().isOk())).path("id").asString());
    }

    private ResultActions prepare(Actor actor, String key, String operation, UUID plan, int version, Integer cows) throws Exception {
        var payload = json.createObjectNode().put("planId", plan.toString()).put("expectedPlanVersion", version)
                .put("operation", operation);
        if (cows != null) payload.put("herdSize", cows);
        return mvc.perform(post("/farms/{farmId}/subscription/orders", actor.farm()).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key)
                .contentType("application/json").content(payload.toString()));
    }

    private Ticket dispatchOrder(Actor actor, UUID order, long amount) {
        URI callback = URI.create("https://app.example/checkout");
        var registry = PaymentGatewayTestFixtures.creating("payos-test", request -> {
            assertThat(request.amount()).isEqualTo(amount);
            return new PaymentLink(request.orderCode(), request.amount(), LINK, URI.create("https://pay.payos.vn/web/demo"), "qr");
        });
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                users.findById(actor.user()).orElseThrow(), null, List.of()));
        try {
            return new PaymentDispatchCoordinator(dispatch, registry, callback, callback).dispatch(actor.farm(), order);
        } finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            attributes.requestCompleted();
        }
    }

    private void sendWebhook(Ticket ticket) throws Exception {
        long code = ticket.request().orderCode();
        var webhook = json.createObjectNode().put("code", "00").put("desc", "success").put("success", true);
        var fields = webhook.putObject("data").put("orderCode", code).put("amount", ticket.request().amount())
                .put("description", "SC123").put("accountNumber", "12345678").put("reference", "owner-payment-" + code)
                .put("transactionDateTime", Instant.now().atOffset(ZoneOffset.ofHours(7))
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).put("currency", "VND").put("paymentLinkId", LINK)
                .put("code", "00").put("desc", "Thành công");
        String canonical = fields.propertyNames().stream().sorted().map(key -> key + "=" + fields.get(key).asString())
                .collect(Collectors.joining("&"));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-checksum-key".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        webhook.put("signature", HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))));
        mvc.perform(post("/webhooks/payos").contentType("application/json").content(webhook.toString()))
                .andExpect(status().isOk());
    }

}
