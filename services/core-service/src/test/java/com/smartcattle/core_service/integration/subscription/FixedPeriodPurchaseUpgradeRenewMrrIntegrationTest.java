package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.platform.stats.PlatformOverviewRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P3 end-to-end integration tests covering T01, T02, T04, T05, T06, T07, T09 (MRR), T12, and High 02 settlement.
 */
@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=ENFORCE",
        "app.subscription.renewal.window-days=35",
        "app.activity.enabled=false"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FixedPeriodPurchaseUpgradeRenewMrrIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @Autowired OwnerPlanTermRepository terms;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired PlatformOverviewRepository platformOverview;
    @Autowired ObjectMapper json;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Test
    void t01_t04_t05_t06_t07_t12_fixedPurchaseUpgradeScheduleRenewAndSecurityBoundaries() throws Exception {
        UUID stdPlan = createActiveFixedPlan("P3_STD_" + shortId(), "Tiêu chuẩn", 1, 199_000L, 1_990_000L,
                "{\"schemaVersion\":4,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\",\"FCR_REPORT\",\"LOT_PROFIT\"],\"limits\":{\"aiAgentWindowLimit\":50,\"aiVisionWindowLimit\":200,\"aiWindowHours\":5}}");
        UUID proPlan = createActiveFixedPlan("P3_PRO_" + shortId(), "Chuyên nghiệp", 2, 399_000L, 3_990_000L,
                "{\"schemaVersion\":4,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\",\"FCR_REPORT\",\"LOT_PROFIT\",\"SUPPORT_PRIORITY\"],\"limits\":{\"aiAgentWindowLimit\":200,\"aiVisionWindowLimit\":1000,\"aiWindowHours\":5}}");
        UUID freePlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        jdbc.update("UPDATE service_plans SET pricing_model = 'FIXED_PERIOD' WHERE id = ?", freePlan);

        Actor owner = actor("FARM_OWNER");
        Actor ownerFarm2 = additional(owner, "ACTIVE", "ACTIVE");
        Actor otherOwner = actor("FARM_OWNER");
        Actor worker = actor("FIELD_WORKER");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), owner.farm(), worker.user());

        // T01: Free plan can never be purchased
        mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "free-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", freePlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1))))
                .andExpect(status().isConflict());

        // T12: Worker cannot prepare a subscription order
        mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", worker.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "worker-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1))))
                .andExpect(status().isForbidden());

        // T02: Stale expectedPriceRevision -> 409 CONFLICT
        mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "stale-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1, "expectedPriceRevision", 99))))
                .andExpect(status().isConflict());

        // Quote Standard 1 month -> 199,000 VND
        mvc.perform(post("/account/quote")
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", stdPlan, "billingPeriodMonths", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.quote.cows").value(1000))
                .andExpect(jsonPath("$.data.quote.staffSeats").value(100))
                .andExpect(jsonPath("$.data.quote.farms").value(10))
                .andExpect(jsonPath("$.data.operation").value("NEW"))
                .andExpect(jsonPath("$.data.payableVnd").value(199000))
                .andExpect(jsonPath("$.data.billingPeriodMonths").value(1));

        // Prepare Standard 1-month order with idempotency key
        String buyKey = "buy-std-" + UUID.randomUUID();
        var orderRes = mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", buyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1, "expectedPriceRevision", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.offer.price").value(199000))
                .andExpect(jsonPath("$.data.billingPeriodMonths").value(1))
                .andReturn();
        UUID buyOrderId = UUID.fromString(json.readTree(orderRes.getResponse().getContentAsString())
                .path("data").path("id").asText());

        // T06: Same key with different billingPeriodMonths (12 instead of 1) -> 409 CONFLICT
        mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", buyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 12))))
                .andExpect(status().isConflict());

        // T06: Second farm of the same owner cannot open another unresolved order simultaneously
        mvc.perform(post("/farms/{farm}/subscription/orders", ownerFarm2.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", ownerFarm2.farm())
                        .header("Idempotency-Key", "farm2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_ORDER_ALREADY_OPEN"));

        // T12: Another owner cannot view owner's order
        mvc.perform(get("/farms/{farm}/subscription/orders/{id}", owner.farm(), buyOrderId)
                        .header("Authorization", otherOwner.bearer())
                        .header("X-Farm-Id", owner.farm()))
                .andExpect(status().isForbidden());

        // Dispatch checkout + settle via verified payment (High 02!) + verify duplicate webhook idempotency (T07)
        dispatchAndSettle(owner, buyOrderId, 199_000L);

        var activeStd = terms.effectiveAt(owner.user(), Instant.now()).orElseThrow();
        assertThat(activeStd.planId()).isEqualTo(stdPlan);
        assertThat(activeStd.herdSize()).isNull();
        assertThat(activeStd.billingPeriodMonths()).isEqualTo(1);
        assertThat(activeStd.fullPeriodPriceVnd()).isEqualTo(199_000L);
        Instant originalEndsAt = activeStd.expiresAt();

        // T04: Mid-term upgrade Standard 1m -> Pro 1m keeps endsAt unchanged and records fullPeriodPriceVnd=399000
        var upgradeQuoteRes = mvc.perform(post("/account/quote")
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", proPlan, "billingPeriodMonths", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("UPGRADE"))
                .andReturn();
        long upgradePayable = json.readTree(upgradeQuoteRes.getResponse().getContentAsString())
                .path("data").path("payableVnd").asLong();
        assertThat(upgradePayable).isBetween(190_000L, 200_000L);

        var upgradeOrderRes = mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "upg-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", proPlan, "expectedPlanVersion", 0,
                                "operation", "CHANGE", "billingPeriodMonths", 1))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode upgData = json.readTree(upgradeOrderRes.getResponse().getContentAsString()).path("data");
        UUID upgOrderId = UUID.fromString(upgData.path("id").asText());
        long upgOrderAmount = upgData.path("offer").path("price").asLong();
        dispatchAndSettle(owner, upgOrderId, upgOrderAmount);

        var activePro = terms.effectiveAt(owner.user(), Instant.now()).orElseThrow();
        assertThat(activePro.planId()).isEqualTo(proPlan);
        assertThat(activePro.expiresAt()).isEqualTo(originalEndsAt);
        assertThat(activePro.billingPeriodMonths()).isEqualTo(1);
        assertThat(activePro.fullPeriodPriceVnd()).isEqualTo(399_000L);

        // T05: Schedule switch to Standard 12m at renewal (zero charge now) and settle RENEW order
        mvc.perform(put("/account/scheduled-change")
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", stdPlan, "billingPeriodMonths", 12))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planId").value(stdPlan.toString()))
                .andExpect(jsonPath("$.data.billingPeriodMonths").value(12));

        mvc.perform(post("/account/quote")
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", proPlan, "billingPeriodMonths", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("RENEW"))
                .andExpect(jsonPath("$.data.plan.id").value(stdPlan.toString()))
                .andExpect(jsonPath("$.data.billingPeriodMonths").value(12))
                .andExpect(jsonPath("$.data.payableVnd").value(1990000));

        var renewOrderRes = mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "renew-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "RENEW", "billingPeriodMonths", 12))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.offer.price").value(1990000))
                .andReturn();
        UUID renewOrderId = UUID.fromString(json.readTree(renewOrderRes.getResponse().getContentAsString())
                .path("data").path("id").asText());
        dispatchAndSettle(owner, renewOrderId, 1_990_000L);

        var nextTerm = terms.effectiveAt(owner.user(), originalEndsAt.plusSeconds(1)).orElseThrow();
        assertThat(nextTerm.planId()).isEqualTo(stdPlan);
        assertThat(nextTerm.billingPeriodMonths()).isEqualTo(12);
        assertThat(nextTerm.fullPeriodPriceVnd()).isEqualTo(1_990_000L);
        assertThat(nextTerm.effectiveAt()).isEqualTo(originalEndsAt);
    }

    @Test
    void legacyRenewalFollowsFixedBookingAndRejectsOldCheckout() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID legacy = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Legacy',1000000,'VND',12,'ACTIVE')
                """, legacy, "LEGACY_" + shortId());
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,
                    expires_at,policy_snapshot,policy_revision)
                VALUES (?,?,?,100,1000000,now()-interval '360 days',now()+interval '5 days',
                    '{"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION"],
                      "limits":{"activeCattle":100,"workerSeats":5,"aiAgentMonthly":50,"aiVisionMonthly":100,"farms":2}}',1)
                """, UUID.randomUUID(), owner.user(), legacy);
        UUID fixed = createActiveFixedPlan("NEXT_" + shortId(), "Next", 1, 199000, 1990000,
                jdbc.queryForObject("SELECT policy::text FROM owner_free_fixed_offer", String.class));
        mvc.perform(put("/account/scheduled-change").header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", fixed, "billingPeriodMonths", 1))))
                .andExpect(status().isOk());
        mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "stale-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", legacy, "expectedPlanVersion", 0,
                                "operation", "RENEW", "herdSize", 100))))
                .andExpect(status().isConflict());
        mvc.perform(post("/account/quote").header("Authorization", owner.bearer())
                        .header("X-Farm-Id", owner.farm()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", legacy, "cows", 100))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("RENEW"))
                .andExpect(jsonPath("$.data.plan.id").value(fixed.toString()))
                .andExpect(jsonPath("$.data.billingPeriodMonths").value(1))
                .andExpect(jsonPath("$.data.payableVnd").value(199000));
    }

    @Test
    void fixedOrderCannotLoseBillingPeriod() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID plan = createActiveFixedPlan("NULL_" + shortId(), "Monthly", 1, 199000, 1990000,
                jdbc.queryForObject("SELECT policy::text FROM owner_free_fixed_offer", String.class));
        var order = mvc.perform(post("/farms/{farm}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", "period-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("planId", plan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1))))
                .andExpect(status().isOk()).andReturn();
        UUID id = UUID.fromString(json.readTree(order.getResponse().getContentAsString()).at("/data/id").asText());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "UPDATE subscription_orders SET billing_period_months=NULL WHERE id=?", id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasMessageContaining("ck_order_fixed_period_required");
    }

    @Test
    void t09_mrrCountsEachOwnerOnceAndDividesByRealBillingPeriodMonths() throws Exception {
        var before = platformOverview.counts(Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(1, ChronoUnit.DAYS));
        long mrrBefore = before.get("mrr_vnd");
        long payingFarmsBefore = before.get("paying_farms");

        UUID stdPlan = createActiveFixedPlan("MRR_STD_" + shortId(), "Tiêu chuẩn", 1, 199_000L, 1_990_000L,
                "{\"schemaVersion\":4,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\",\"FCR_REPORT\",\"LOT_PROFIT\"],\"limits\":{\"aiAgentWindowLimit\":50,\"aiVisionWindowLimit\":200,\"aiWindowHours\":5}}");
        UUID proPlan = createActiveFixedPlan("MRR_PRO_" + shortId(), "Chuyên nghiệp", 2, 399_000L, 3_990_000L,
                "{\"schemaVersion\":4,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\",\"FCR_REPORT\",\"LOT_PROFIT\",\"SUPPORT_PRIORITY\"],\"limits\":{\"aiAgentWindowLimit\":200,\"aiVisionWindowLimit\":1000,\"aiWindowHours\":5}}");

        // Owner 1: 3 farms, Standard 1-month (199,000 / 1 = 199,000)
        Actor owner1 = actor("FARM_OWNER");
        additional(owner1, "ACTIVE", "ACTIVE");
        additional(owner1, "ACTIVE", "ACTIVE");
        var o1Order = mvc.perform(post("/farms/{farm}/subscription/orders", owner1.farm())
                        .header("Authorization", owner1.bearer())
                        .header("X-Farm-Id", owner1.farm())
                        .header("Idempotency-Key", "mrr1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", stdPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 1))))
                .andExpect(status().isOk()).andReturn();
        dispatchAndSettle(owner1, UUID.fromString(json.readTree(o1Order.getResponse().getContentAsString())
                .path("data").path("id").asText()), 199_000L);

        // Owner 2: 2 farms, Pro 12-month (3,990,000 / 12 = 332,500)
        Actor owner2 = actor("FARM_OWNER");
        additional(owner2, "ACTIVE", "ACTIVE");
        var o2Order = mvc.perform(post("/farms/{farm}/subscription/orders", owner2.farm())
                        .header("Authorization", owner2.bearer())
                        .header("X-Farm-Id", owner2.farm())
                        .header("Idempotency-Key", "mrr2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planId", proPlan, "expectedPlanVersion", 0,
                                "operation", "PURCHASE", "billingPeriodMonths", 12))))
                .andExpect(status().isOk()).andReturn();
        dispatchAndSettle(owner2, UUID.fromString(json.readTree(o2Order.getResponse().getContentAsString())
                .path("data").path("id").asText()), 3_990_000L);

        // Exact T09 MRR delta: 199,000 + 332,500 = 531,500 VND across 2 owners & 5 farms!
        var after = platformOverview.counts(Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(1, ChronoUnit.DAYS));
        assertThat(after.get("mrr_vnd") - mrrBefore).isEqualTo(531_500L);
        assertThat(after.get("paying_farms") - payingFarmsBefore).isEqualTo(5L);
    }

    private void dispatchAndSettle(Actor owner, UUID orderId, long amountVnd) {
        String linkId = "link-" + UUID.randomUUID();
        URI callback = URI.create("https://app.example/checkout");
        var registry = PaymentGatewayTestFixtures.creating("payos-test", request -> {
            assertThat(request.amount()).isEqualTo(amountVnd);
            return new PaymentLink(request.orderCode(), request.amount(), linkId,
                    URI.create("https://pay.payos.vn/web/demo"), "qr");
        });
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                users.findById(owner.user()).orElseThrow(), null, List.of()));
        long orderCode;
        try {
            var ticket = new PaymentDispatchCoordinator(dispatch, registry, callback, callback)
                    .dispatch(owner.farm(), orderId);
            orderCode = ticket.request().orderCode();
        } finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            attributes.requestCompleted();
        }

        String ref = "REF-" + UUID.randomUUID();
        String hash = "HASH-" + UUID.randomUUID();

        // T07: Wrong amount webhook is rejected without granting entitlement
        var wrongEvent = new VerifiedPaymentEvent(orderCode, amountVnd - 1, "VND", linkId,
                "WRONG-" + ref, "00", true, "2026-12-14 12:00:00", "WRONG-" + hash);
        var rejected = settlements.accept("payos-test", wrongEvent);
        assertThat(rejected.state()).isEqualTo("REJECTED");

        // Verified webhook accepted & applied
        var verifiedEvent = new VerifiedPaymentEvent(orderCode, amountVnd, "VND", linkId,
                ref, "00", true, "2026-12-14 12:00:00", hash);
        var accepted = settlements.accept("payos-test", verifiedEvent);
        assertThat(accepted.state()).isEqualTo("VERIFIED");
        var applied = settlements.apply(accepted.eventId());
        assertThat(applied.state()).isEqualTo("APPLIED");

        // T07: Duplicate webhook is strictly idempotent
        var dup = settlements.accept("payos-test", verifiedEvent);
        assertThat(dup.eventId()).isEqualTo(accepted.eventId());
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
    }

    private UUID createActiveFixedPlan(String code, String name, int tierRank, long monthly, long yearly, String policyJson) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id, code, name, price, currency, billing_period_months, status,
                    pricing_model, tier_rank, fixed_policy, fixed_policy_revision)
                VALUES (?, ?, ?, ?, 'VND', 1, 'ACTIVE', 'FIXED_PERIOD', ?, ?::jsonb, 1)
                """, id, code, name, monthly, tierRank, policyJson);
        jdbc.update("""
                INSERT INTO service_plan_period_prices(id, service_plan_id, billing_period_months, price_vnd, currency, status, price_revision)
                VALUES (gen_random_uuid(), ?, 1, ?, 'VND', 'ACTIVE', 1),
                       (gen_random_uuid(), ?, 12, ?, 'VND', 'ACTIVE', 1)
                """, id, monthly, id, yearly);
        return id;
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
