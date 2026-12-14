package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=OFF", "app.activity.enabled=false",
        "app.payos.enabled=true", "app.payos.channel=payos-test",
        "app.payos.client-id=test-client-id", "app.payos.api-key=test-api-key", "app.payos.checksum-key=test-checksum-key",
        "app.payos.cancel-url=https://app.example/cancel", "app.payos.return-url=https://app.example/return",
        "app.email.outbox.delivery-enabled=false"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerPurchaseSettlementIntegrationTest extends MultiFarmTestFixture {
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
    @Autowired PlatformTransactionManager transactions;
    private Actor owner;
    private UUID target;
    private UUID freeTerm;

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @BeforeEach void fixtures() {
        owner = actor("FARM_OWNER");
        target = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,'Tiêu chuẩn',490000,'VND',12,'ACTIVE',?::jsonb,1)
                """, target, "OWNER_PAY_" + target, STANDARD);
        UUID basic = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        freeTerm = UUID.randomUUID();
        var free = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(50L, 3L, 20L, 50L, 1L));
        terms.insert(new OwnerTerm(freeTerm, owner.user(), basic, 50, BigDecimal.ZERO,
                Instant.now().minus(1, ChronoUnit.DAYS), null, new PolicySnapshot(basic, 1, free)));
    }

    @Test void aPurchaseWithoutAHerdIsInvalidInput() throws Exception {
        mvc.perform(post("/farms/{farmId}/subscription/orders", owner.farm())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
                        .content("""
                                {"planId":"%s","expectedPlanVersion":0,"operation":"PURCHASE"}
                                """.formatted(target)))
                .andExpect(status().isBadRequest());
    }

    @Test void aNewFarmOwnerCannotSeeOrdersFromTheEarlierAccount() throws Exception {
        UUID order = prepareStandard(owner);
        Actor replacement = actor("FARM_OWNER");
        jdbc.update("UPDATE farm_memberships SET user_id=? WHERE id=?", replacement.user(), owner.membership());
        mvc.perform(get("/farms/{farmId}/subscription/orders/{id}", owner.farm(), order)
                        .header("Authorization", replacement.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/farms/{farmId}/subscription/orders", owner.farm())
                        .header("Authorization", replacement.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test void anOwnerOrderReplaysWithoutReplacingItsSnapshot() throws Exception {
        String key = UUID.randomUUID().toString();
        var first = data(prepare(owner, 200, key).andExpect(status().isOk()));
        var replay = data(prepare(owner, 200, key).andExpect(status().isOk()));
        assertThat(replay).isEqualTo(first);
        prepare(owner, 250, key).andExpect(status().isConflict());
    }

    @Test void verifiedTransferForARetiredFarmOrderIsKeptForOperatorReview() throws Exception {
        UUID order = prepareStandard(owner);
        Ticket ticket = dispatchOrder(owner, order);
        jdbc.update("""
                UPDATE subscription_orders SET owner_user_id=NULL,herd_size=NULL,
                    entitlement_policy_snapshot='{"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION"],
                       "limits":{"activeCattle":200,"workerSeats":7,"aiAgentMonthly":200,"aiVisionMonthly":300}}'::jsonb
                WHERE id=?
                """, order);
        sendWebhook(ticket);

        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?",
                Long.class, order)).isZero();
    }

    @Test void paidOrderCreatesAnOwnerTermWithTheSnapshot() throws Exception {
        Actor otherFarm = additional(owner, "ACTIVE", "ACTIVE");
        UUID order = prepareStandard(owner);
        sendWebhook(dispatchOrder(owner, order));

        OwnerTerm paid = assertPaid(order);
        assertThat(jdbc.queryForObject("SELECT converted_at FROM owner_plan_terms WHERE id=?", Instant.class, freeTerm))
                .isEqualTo(paid.effectiveAt());
        assertThat(resolver.resolve(otherFarm.farm(), paid.effectiveAt()).snapshot()).isEqualTo(paid.snapshot());
        assertThat(jdbc.queryForObject("SELECT to_regclass('farm_subscriptions') IS NULL", Boolean.class)).isTrue();
    }

    @Test void theSameWebhookTwiceCreatesOneTerm() throws Exception {
        UUID order = prepareStandard(owner);
        Ticket ticket = dispatchOrder(owner, order);
        sendWebhook(ticket);
        sendWebhook(ticket);
        UUID event = jdbc.queryForObject("SELECT payment_event_id FROM subscription_payment_settlements WHERE subscription_order_id=?",
                UUID.class, order);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");

        assertPaid(order);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?", Long.class, order))
                .isEqualTo(1);
    }

    @Test void repricingTheCatalogDoesNotTouchABoughtTerm() throws Exception {
        UUID order = prepareStandard(owner);
        jdbc.update("""
                UPDATE service_plans SET price=990000,
                    formula=jsonb_set(formula,'{perCowVnd}','25000'), formula_revision=2, version=1 WHERE id=?
                """, target);

        sendWebhook(dispatchOrder(owner, order));
        assertPaid(order);
        var before = jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE source_order_id=?", order);
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{staffBase}','2'), formula_revision=3 WHERE id=?", target);
        assertThat(jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE source_order_id=?", order)).isEqualTo(before);
    }

    @Test void simultaneousPurchasesFromTwoFarmsOpenAndApplyOnlyOneOrder() throws Exception {
        Actor second = additional(owner, "ACTIVE", "ACTIVE");
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> concurrentPrepare(owner, ready, start));
            var other = threads.submit(() -> concurrentPrepare(second, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), other.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            start.countDown();
        }
        var rows = jdbc.queryForList("SELECT id,farm_id FROM subscription_orders WHERE owner_user_id=?", owner.user());
        assertThat(rows).hasSize(1);
        UUID order = (UUID) rows.getFirst().get("id");
        Actor selected = rows.getFirst().get("farm_id").equals(owner.farm()) ? owner : second;
        sendWebhook(dispatchOrder(selected, order));
        assertPaid(order);
    }

    @Test void aDispatchWaitingOnTheOwnerLockRechecksOrderExpiryBeforeCallingPayOs() throws Exception {
        UUID order = prepareStandard(owner);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var attempt = new TransactionTemplate(transactions).execute(status -> {
                jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> null, "owner-purchase:" + owner.user());
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                var waiting = executor.submit(() -> dispatchOrder(owner, order));
                await().pollInSameThread().atMost(Duration.ofSeconds(5)).until(() -> Boolean.TRUE.equals(
                        FreshPgActivity.queryForObject(jdbc, """
                                SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                                    AND wait_event='advisory' AND ?=ANY(pg_blocking_pids(pid)))
                                """, Boolean.class, blocker)));
                jdbc.update("UPDATE subscription_orders SET expires_at=created_at + interval '1 millisecond' WHERE id=?", order);
                return waiting;
            });

            assertThatThrownBy(() -> attempt.get(10, TimeUnit.SECONDS)).cause()
                    .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
    }

    @Test void aDifferentCurrentOwnerCannotDispatchAnEarlierAccountsPurchase() throws Exception {
        UUID order = prepareStandard(owner);
        Actor replacement = actor("FARM_OWNER");
        jdbc.update("UPDATE farm_memberships SET user_id=? WHERE id=?", replacement.user(), owner.membership());
        Actor current = new Actor(replacement.user(), owner.farm(), owner.membership(), replacement.bearer());

        assertThatThrownBy(() -> dispatchOrder(current, order)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
    }

    @Test void anApplyFailureRollsBackFreeConversionAndCanRetryFromVerifiedPayment() throws Exception {
        UUID order = prepareStandard(owner);
        Ticket ticket = dispatchOrder(owner, order);
        jdbc.execute("ALTER TABLE owner_plan_terms ADD CONSTRAINT test_term_insert_failure CHECK (source_order_id IS NULL) NOT VALID");
        try {
            sendWebhook(ticket);
            assertThat(jdbc.queryForObject("SELECT converted_at FROM owner_plan_terms WHERE id=?", Instant.class, freeTerm)).isNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?", Long.class, order)).isZero();
        } finally {
            jdbc.execute("ALTER TABLE owner_plan_terms DROP CONSTRAINT test_term_insert_failure");
        }
        UUID event = jdbc.queryForObject("SELECT payment_event_id FROM subscription_payment_settlements WHERE subscription_order_id=?",
                UUID.class, order);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        assertPaid(order);
    }

    @Test void prepareRejectsWrongStepOversizeAndAnAllowanceBelowTheOwnedHerd() throws Exception {
        prepare(owner, 225).andExpect(status().isBadRequest());
        prepare(owner, 1_050).andExpect(status().isBadRequest());
        Actor another = additional(owner, "ACTIVE", "ACTIVE");
        jdbc.update("""
                WITH herd AS (
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                    SELECT gen_random_uuid(),?,concat('OWNER-HERD-',n),'Brahman','MALE',CURRENT_DATE-730,'ACTIVE'
                    FROM generate_series(1,51) n RETURNING id,farm_id
                )
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                    initial_weight_kg,initial_health_status,created_by)
                SELECT gen_random_uuid(),farm_id,id,'Test intake',CURRENT_DATE,0,100,'Healthy',? FROM herd
                """, another.farm(), owner.user());
        prepare(owner, 50).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE owner_user_id=?", Long.class, owner.user()))
                .isZero();
    }

    private UUID prepareStandard(Actor actor) throws Exception {
        return UUID.fromString(data(prepare(actor, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.offer.price").value(ANNUAL_PRICE))
                .andExpect(jsonPath("$.data.policySnapshot.policy.schemaVersion").value(3))).path("id").asString());
    }

    private int concurrentPrepare(Actor actor, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return prepare(actor, 200).andReturn().getResponse().getStatus();
    }

    private ResultActions prepare(Actor actor, int cows) throws Exception {
        return prepare(actor, cows, UUID.randomUUID().toString());
    }

    private ResultActions prepare(Actor actor, int cows, String key) throws Exception {
        return mvc.perform(post("/farms/{farmId}/subscription/orders", actor.farm()).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key)
                .contentType("application/json").content("""
                        {"planId":"%s","expectedPlanVersion":0,"operation":"PURCHASE","herdSize":%s}
                        """.formatted(target, cows)));
    }

    private Ticket dispatchOrder(Actor actor, UUID order) {
        URI callback = URI.create("https://app.example/checkout");
        var registry = PaymentGatewayTestFixtures.creating("payos-test", request -> {
            assertThat(request.amount()).isEqualTo(ANNUAL_PRICE);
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
                .put("transactionDateTime", "2026-12-08 10:20:30").put("currency", "VND").put("paymentLinkId", LINK)
                .put("code", "00").put("desc", "Thành công");
        String canonical = fields.propertyNames().stream().sorted().map(key -> key + "=" + fields.get(key).asString())
                .collect(Collectors.joining("&"));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-checksum-key".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        webhook.put("signature", HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))));
        mvc.perform(post("/webhooks/payos").contentType("application/json").content(webhook.toString()))
                .andExpect(status().isOk());
    }

    private OwnerTerm assertPaid(UUID order) {
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("APPLIED");
        UUID id = jdbc.queryForObject("SELECT id FROM owner_plan_terms WHERE source_order_id=?", UUID.class, order);
        var paid = terms.effectiveAt(owner.user(), Instant.now()).orElseThrow();
        assertThat(paid.id()).isEqualTo(id);
        assertThat(paid.planId()).isEqualTo(target);
        assertThat(paid.herdSize()).isEqualTo(200);
        assertThat(paid.priceVnd()).isEqualByComparingTo(BigDecimal.valueOf(ANNUAL_PRICE));
        assertThat(paid.snapshot().policyRevision()).isEqualTo(1);
        assertThat(paid.snapshot().policy().limits()).isEqualTo(new PolicyLimits(200L, 7L, 200L, 300L, 3L));
        assertThat(paid.snapshot().policy().capabilities()).containsExactlyInAnyOrder(
                Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT, Capability.LOT_PROFIT);
        return paid;
    }
}
