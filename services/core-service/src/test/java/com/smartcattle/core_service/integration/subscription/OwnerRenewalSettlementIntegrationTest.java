package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import io.micrometer.core.instrument.MeterRegistry;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class OwnerRenewalSettlementIntegrationTest extends MultiFarmTestFixture {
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
    @Autowired EntitlementUsageRepository usage;
    @Autowired AiQuotaResolver quotas;
    @Autowired MeterRegistry meters;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @MockitoBean(name = "aiUsageClock") Clock accountClock;
    private Actor owner;
    private UUID target;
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
                """, target, "OWNER_RENEW_" + target, STANDARD);
        UUID purchase = orderId(prepare(owner, UUID.randomUUID().toString(), "PURCHASE", target, 0, 200));
        sendWebhook(dispatchOrder(owner, purchase, ANNUAL_PRICE));
        basis = jdbc.queryForObject("SELECT id FROM owner_plan_terms WHERE source_order_id=?", UUID.class, purchase);
        setOldEnd(2);
    }

    @Test void renewalContinuesFromTheOldEndDate() throws Exception {
        jdbc.update("""
                UPDATE service_plans SET formula=jsonb_set(formula,'{perCowVnd}','17000'), formula_revision=2,version=1 WHERE id=?
                """, target);
        long newPrice = 3_890_000;
        var newEnd = oldEnd.atOffset(ZoneOffset.UTC).plusMonths(12).toInstant();
        var before = jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", basis);
        for (String path : List.of("/subscription/quote", "/account/quote")) {
            mvc.perform(post(path).header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                    .contentType("application/json").content("{\"planId\":\"%s\",\"cows\":200}".formatted(target)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.operation").value("RENEW"))
                    .andExpect(jsonPath("$.data.payableVnd").value(newPrice))
                    .andExpect(jsonPath("$.data.appliesAt").value(oldEnd.toString()))
                    .andExpect(jsonPath("$.data.endsAt").value(newEnd.toString()));
        }
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 1, null)
                .andExpect(jsonPath("$.data.offer.price").value(newPrice))
                .andExpect(jsonPath("$.data.herdSize").value(200))
                .andExpect(jsonPath("$.data.policySnapshot.policyRevision").value(2))
                .andExpect(jsonPath("$.data.basisExpiresAt").value(oldEnd.toString())));
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{staffBase}','4'),formula_revision=3 WHERE id=?", target);
        sendWebhook(dispatchOrder(owner, renewal, newPrice));

        assertThat(jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", basis)).isEqualTo(before);
        assertThat(terms.effectiveAt(owner.user(), oldEnd.minusNanos(1000)).orElseThrow().id()).isEqualTo(basis);
        OwnerTerm next = terms.effectiveAt(owner.user(), oldEnd).orElseThrow();
        assertThat(next.id()).isEqualTo(jdbc.queryForObject(
                "SELECT id FROM owner_plan_terms WHERE source_order_id=?", UUID.class, renewal));
        assertThat(next.effectiveAt()).isEqualTo(oldEnd);
        assertThat(next.expiresAt()).isEqualTo(newEnd);
        assertThat(next.priceVnd()).isEqualByComparingTo(BigDecimal.valueOf(newPrice));
        assertThat(next.snapshot().policyRevision()).isEqualTo(2);
        assertThat(next.snapshot().policy().limits().workerSeats()).isEqualTo(7);
        mvc.perform(get("/account/overview").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.endsAt").value(oldEnd.toString()))
                .andExpect(jsonPath("$.data.plan.priceVnd").value(ANNUAL_PRICE));
        assertThat(resolver.resolve(owner.farm(), oldEnd).snapshot()).isEqualTo(next.snapshot());
        when(accountClock.instant()).thenReturn(oldEnd);
        mvc.perform(get("/account/overview").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.startedAt").value(oldEnd.toString()))
                .andExpect(jsonPath("$.data.plan.endsAt").value(newEnd.toString()))
                .andExpect(jsonPath("$.data.plan.priceVnd").value(newPrice))
                .andExpect(jsonPath("$.data.meters[0].limit").value(200));
    }

    @Test void renewalRejectsBeforeTheWindowAndAfterCoverageEnds() throws Exception {
        setOldEnd(8);
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_STATE_CHANGED"))
                .andExpect(jsonPath("$.message").value("Renewal opens at " + oldEnd.minus(7, ChronoUnit.DAYS)));
        setOldEnd(-8);
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_STATE_CHANGED"))
                .andExpect(jsonPath("$.message").value("An unexpired paid owner term is required for renewal"));
    }

    @Test void renewalRequiresTheCurrentPlanAndHerdSize() throws Exception {
        prepare(owner, UUID.randomUUID().toString(), "RENEW", UUID.randomUUID(), 0, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_STATE_CHANGED"));
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 250)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test void anOpenOrCompletedRenewalPreventsAnotherOrderForThisTerm() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID renewal = orderId(prepare(owner, key, "RENEW", target, 0, null));
        assertThat(orderId(prepare(owner, key, "RENEW", target, 0, null))).isEqualTo(renewal);
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_ORDER_ALREADY_OPEN"));
        Ticket ticket = dispatchOrder(owner, renewal, ANNUAL_PRICE);
        sendWebhook(ticket);
        sendWebhook(ticket);
        UUID event = jdbc.queryForObject("SELECT payment_event_id FROM subscription_payment_settlements WHERE subscription_order_id=?",
                UUID.class, renewal);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?", Long.class, renewal))
                .isEqualTo(1);
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_STATE_CHANGED"));
    }

    @Test void concurrentRequestsFromTwoOwnedFarmsOpenOnlyOneRenewal() throws Exception {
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
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE owner_user_id=? AND operation='RENEW'",
                Long.class, owner.user())).isEqualTo(1);
    }

    @Test void aChangedTermPreventsDispatchBeforeTheProviderReceivesAnOrder() throws Exception {
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200));
        shortenBasis();

        assertThatThrownBy(() -> dispatchOrder(owner, renewal, ANNUAL_PRICE)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_STATE_CHANGED));
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, renewal))
                .isNull();
    }

    @Test void aChangedTermAfterDispatchSendsVerifiedMoneyToReconciliation() throws Exception {
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, 200));
        Ticket ticket = dispatchOrder(owner, renewal, ANNUAL_PRICE);
        shortenBasis();

        sendWebhook(ticket);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, renewal)).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?", Long.class, renewal))
                .isZero();
    }

    @Test void overviewAndRenewalUseTheEffectiveEndOfAPaidTerm() throws Exception {
        shortenBasis();
        Instant effectiveEnd = oldEnd.minus(1, ChronoUnit.HOURS);
        mvc.perform(get("/account/overview").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.endsAt").value(effectiveEnd.toString()));
        prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.basisExpiresAt").value(effectiveEnd.toString()));
    }

    private void shortenBasis() {
        jdbc.update("UPDATE owner_plan_terms SET converted_at=? WHERE id=?",
                Timestamp.from(oldEnd.minus(1, ChronoUnit.HOURS)), basis);
    }

    @Test void payingInGraceContinuesFromTheOldEnd() throws Exception {
        setOldEnd(-2);
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.state").value("GRACE"));
        mvc.perform(post("/account/quote").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                .contentType("application/json").content("{\"planId\":\"%s\",\"cows\":200}".formatted(target)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.operation").value("RENEW"))
                .andExpect(jsonPath("$.data.appliesAt").value(oldEnd.toString()));
        UUID renewal = orderId(prepare(owner, UUID.randomUUID().toString(), "RENEW", target, 0, null));
        sendWebhook(dispatchOrder(owner, renewal, ANNUAL_PRICE));
        var renewed = terms.effectiveAt(owner.user(), Instant.now()).orElseThrow();
        assertThat(renewed.effectiveAt()).isEqualTo(oldEnd);
        assertThat(renewed.expiresAt()).isEqualTo(oldEnd.atOffset(ZoneOffset.UTC).plusMonths(12).toInstant());
    }

    @Test void graceKeepsEverythingWorking() throws Exception {
        setOldEnd(-1);
        assertThat(resolver.resolve(owner.farm(), Instant.now()).snapshot().policy().limits().activeCattle()).isEqualTo(200L);
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.state").value("GRACE"))
                .andExpect(jsonPath("$.data.plan.endsAt").value(oldEnd.toString()));
    }

    @Test void afterGraceReturnsToFreeWithoutUsingANewAllocation() throws Exception {
        setOldEnd(-8);
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.isFree").value(true))
                .andExpect(jsonPath("$.data.plan.state").value("OK")).andExpect(jsonPath("$.data.plan.cows").value(50));
        assertThat(resolver.resolve(owner.farm(), Instant.now()).snapshot().policy().limits().activeCattle()).isEqualTo(50L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Long.class, owner.user()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE owner_user_id=?", Long.class, owner.user()))
                .isEqualTo(1);
    }

    @Test void overLimitBlocksOnlyNewCowsWorkersAndAiAndBuyingLeavesOverLimit() throws Exception {
        setOldEnd(-8);
        Actor other = additional(owner, "ACTIVE", "ACTIVE");
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.state").value("OVER_LIMIT"))
                .andExpect(jsonPath("$.data.farms.length()").value(2));
        var strict = new SubscriptionFeatureGuard(new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                resolver, usage, jdbc, meters);
        for (Capacity capacity : List.of(Capacity.ACTIVE_CATTLE, Capacity.WORKER_SEATS)) {
            assertThatThrownBy(() -> strict.requireIncrease(owner.farm(), capacity, 1))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED));
        }
        assertThat(quotas.resolve(owner.farm(), AiMeter.VISION, Instant.now()).limit()).isZero();
        assertThat(resolver.resolve(other.farm(), Instant.now()).snapshot().policy().limits().activeCattle()).isEqualTo(50L);
        UUID purchase = orderId(prepare(owner, UUID.randomUUID().toString(), "PURCHASE", target, 0, 200));
        sendWebhook(dispatchOrder(owner, purchase, ANNUAL_PRICE));
        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.state").value("OK"))
                .andExpect(jsonPath("$.data.isFree").value(false));
    }

    @Test void noCattleDataIsHidden() throws Exception {
        setOldEnd(-8);
        Actor other = additional(owner, "ACTIVE", "ACTIVE");
        UUID animal = UUID.randomUUID();
        jdbc.update("""
                WITH herd AS (
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,'OWNER-HERD-1','Brahman','MALE',CURRENT_DATE-730,'ACTIVE')
                    RETURNING id,farm_id
                )
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                    initial_weight_kg,initial_health_status,created_by)
                SELECT ?,farm_id,id,'Test intake',CURRENT_DATE,0,100,'Healthy',? FROM herd
                """, animal, other.farm(), UUID.randomUUID(), owner.user());

        overview().andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.state").value("OVER_LIMIT"));
        mvc.perform(get("/cattle/{id}", animal).header("Authorization", owner.bearer()).header("X-Farm-Id", other.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(animal.toString()));
    }

    private ResultActions overview() throws Exception {
        return mvc.perform(get("/account/overview").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()));
    }

    private int concurrentPrepare(Actor actor, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return prepare(actor, UUID.randomUUID().toString(), "RENEW", target, 0, 200).andReturn().getResponse().getStatus();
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
