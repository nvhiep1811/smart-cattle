package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.platform.stats.PlatformStatsRepository;
import com.smartcattle.core_service.domain.platform.stats.RegionalStatsResponse;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.repository.PaymentRecoveryRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentSettlementIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void dropSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService ledger;
    @Autowired PaymentSettlementService settlements;
    @Autowired PaymentRecoveryRepository recoveryQueries;
    @Autowired PaymentRecoveryService recovery;
    @Autowired PlatformStatsRepository regionalStats;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DataSource source;
    private UUID farm;
    private UUID plan;
    private UUID secondPlan;
    private UUID order;
    private User owner;
    private ServletRequestAttributes requestAttributes;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        plan = UUID.randomUUID();
        String name = "settlement_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Settlement test')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        OwnerPlanPaymentFixture.plan(jdbc, plan, "SETTLEMENT_" + plan, "Paid", 10000);
        requestAttributes = authenticate();
        order = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50)).id();
        var intent = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        ledger.complete(intent, new PaymentLink(intent.request().orderCode(), intent.request().amount(),
                "pay-link", URI.create("https://pay.payos.vn/web/pay-link"), "qr"));
    }

    private ServletRequestAttributes authenticate() {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        return attributes;
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        if (requestAttributes != null) requestAttributes.requestCompleted();
        if (farm != null) {
            jdbc.update("DELETE FROM owner_term_renewal_orders WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM owner_term_upgrade_orders WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            OwnerPlanPaymentFixture.cleanTerms(jdbc, farm);
            jdbc.update("""
                    DELETE FROM email_outbox WHERE idempotency_key IN (
                        SELECT 'payment-settlement:' || id::text FROM subscription_payment_settlements WHERE farm_id=?)
                    """, farm);
            jdbc.update("DELETE FROM subscription_payment_recovery_audit WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM subscription_payment_recovery WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM subscription_payment_settlements WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_events WHERE provider_channel='test-channel' AND "
                    + "(subscription_order_id IN (SELECT id FROM subscription_orders WHERE farm_id=?) "
                    + "OR (subscription_order_id IS NULL AND provider_reference LIKE 'bank-ref-%'))", farm);
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        if (secondPlan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", secondPlan);
        if (owner != null) users.deleteById(owner.getId());
    }

    @Test void acceptsSignedBindingAsVerifiedAndDeduplicatesReplay() {
        long code = providerCode();
        VerifiedPaymentEvent event = event(code, "bank-ref-1", 10000, true, "00");

        var first = settlements.accept("test-channel", event);
        var replay = settlements.accept("test-channel", event);

        assertThat(first.state()).isEqualTo("VERIFIED");
        assertThat(replay.eventId()).isEqualTo(first.eventId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class)).isEqualTo(1);
    }

    @Test void deduplicatesConcurrentWebhookDelivery() throws Exception {
        long code = providerCode();
        VerifiedPaymentEvent event = event(code, "bank-ref-concurrent", 10000, true, "00");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var firstFuture = executor.submit(() -> settlements.accept("test-channel", event));
            var secondFuture = executor.submit(() -> settlements.accept("test-channel", event));
            var first = firstFuture.get();
            var second = secondFuture.get();
            assertThat(first.eventId()).isEqualTo(second.eventId());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test void rejectsAmountMismatchWithoutCreatingSettlement() {
        var result = settlements.accept("test-channel", event(providerCode(), "bank-ref-2", 9999, true, "00"));

        assertThat(result.state()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class)).isZero();
    }

    @Test void acceptsPaidRecoveryWithProviderReferenceAsSettlementEvidence() {
        var coordinator = new PaymentReconciliationCoordinator(ledger,
                PaymentGatewayTestFixtures.querying("test-channel", (orderCode, expectedAmount) ->
                        new Observation(orderCode, expectedAmount, "pay-link",
                                "PAID", expectedAmount, 0, "bank-ref-recovery")), settlements);

        var recorded = coordinator.reconcile(farm, order);
        UUID eventId = jdbc.queryForObject("SELECT id FROM subscription_payment_events WHERE subscription_order_id=?",
                UUID.class, order);

        assertThat(recorded.observation().status()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE id=?", String.class, eventId))
                .isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class)).isEqualTo(1);

        assertThat(settlements.apply(eventId).state()).isEqualTo("APPLIED");
    }

    @Test void rejectsAReplayThatReusesAProviderReferenceWithDifferentData() {
        settlements.accept("test-channel", event(providerCode(), "bank-ref-conflict", 10000, true, "00"));

        assertThatThrownBy(() -> settlements.accept("test-channel",
                event(providerCode(), "bank-ref-conflict", 9999, true, "00")))
                .isInstanceOf(AppException.class);
    }

    @Test void rejectsAReplayThatReusesAProviderReferenceWithDifferentProviderOutcome() {
        settlements.accept("test-channel", event(providerCode(), "bank-ref-outcome-conflict", 10000, false, "01"));

        assertThatThrownBy(() -> settlements.accept("test-channel",
                event(providerCode(), "bank-ref-outcome-conflict", 10000, true, "00")))
                .isInstanceOf(AppException.class);
    }

    @Test void treatsProviderRecoveryOfAWebhookReferenceAsIdempotent() {
        var webhook = settlements.accept("test-channel",
                event(providerCode(), "bank-ref-recovery-replay", 10000, true, "00"));

        var recovery = settlements.accept("test-channel", PayOsPaymentEvidence.recovered(new Observation(providerCode(), 10000, "pay-link", "PAID", 10000, 0,
                        "bank-ref-recovery-replay")));

        assertThat(recovery.eventId()).isEqualTo(webhook.eventId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recoveryAndWebhookInEitherOrderPublishOnlyOneEntitlementAndReceipt(boolean recoveryFirst) {
        var recovered = PayOsPaymentEvidence.recovered(new Observation(providerCode(), 10000, "pay-link",
                "PAID", 10000, 0, "bank-ref-either-order"));
        var webhook = event(providerCode(), "bank-ref-either-order", 10000, true, "00");
        var first = settlements.accept("test-channel", recoveryFirst ? recovered : webhook);
        assertThat(settlements.apply(first.eventId()).state()).isEqualTo("APPLIED");
        var second = settlements.accept("test-channel", recoveryFirst ? webhook : recovered);
        assertThat(second.eventId()).isEqualTo(first.eventId());
        assertThat(settlements.apply(second.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE farm_id=?",
                Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?",
                Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "payment-settlement:" + first.settlementId())).isEqualTo(1);
    }

    @Test void rejectsPaidRecoveryWhenProviderReportsAPartialPayment() {
        assertThatThrownBy(() -> settlements.accept("test-channel", PayOsPaymentEvidence.recovered(new Observation(providerCode(), 10000, "pay-link", "PAID", 9000, 1000,
                        "bank-ref-partial"))))
                .isInstanceOf(AppException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class))
                .isZero();
    }

    @Test void rejectsPaidRecoveryWhenProviderReportsOutstandingAmount() {
        assertThatThrownBy(() -> settlements.accept("test-channel", PayOsPaymentEvidence.recovered(new Observation(providerCode(), 10000, "pay-link", "PAID", 10000, 1,
                        "bank-ref-outstanding"))))
                .isInstanceOf(AppException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class))
                .isZero();
    }

    @Test void keepsSignedButUnmatchedEventsForAuditWithoutGrantingAccess() {
        var result = settlements.accept("test-channel", event(providerCode() + 1, "bank-ref-3", 10000, true, "00"));

        assertThat(result.state()).isEqualTo("UNMATCHED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements", Integer.class)).isZero();
    }

    @Test void appliesPurchaseOnceAndKeepsPaymentEvidenceSeparateFromDispatchState() {
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-4", 10000, true, "00"));

        var applied = settlements.apply(accepted.eventId());
        var replay = settlements.apply(accepted.eventId());

        assertThat(applied.state()).isEqualTo("APPLIED");
        assertThat(replay.state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=? AND service_plan_id=?",
                Integer.class, order, plan)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?",
                Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "payment-settlement:" + applied.settlementId())).isEqualTo(1);
    }

    @Test void literalPlaceholderInPlanNameDoesNotRollbackPaidEntitlement() {
        String literal = "Premium %{literal} %{reference}";
        jdbc.update("UPDATE subscription_orders SET offer=jsonb_set(offer,'{name}',to_jsonb(?::text)) WHERE id=?",
                literal, order);
        var accepted = settlements.accept("test-channel",
                event(providerCode(), "bank-ref-literal-plan", 10000, true, "00"));

        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "payment-settlement:" + accepted.settlementId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT plain_variables->>'planName' FROM email_outbox WHERE idempotency_key=?",
                String.class, "payment-settlement:" + accepted.settlementId())).isEqualTo(literal);
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM owner_plan_terms WHERE source_order_id=?",
                UUID.class, order)).isEqualTo(plan);
    }

    @Test void failingSettlementBatchDoesNotStarveLaterValidPayment() {
        var accepted = settlements.accept("test-channel",
                event(providerCode(), "bank-ref-fair-valid", 10000, true, "00"));
        Instant old = Instant.now().minus(1, ChronoUnit.HOURS);
        for (int i = 0; i < 50; i++) {
            UUID oldOrder = UUID.randomUUID();
            UUID oldEvent = UUID.randomUUID();
            Timestamp created = Timestamp.from(old.plusSeconds(i));
            jdbc.update("""
                    INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                      operation,offer,status,created_at,expires_at)
                    SELECT ?,farm_id,actor_id,?,plan_id,plan_version,operation,offer,'EXPIRED',?,?
                    FROM subscription_orders WHERE id=?
                    """, oldOrder, "fair-" + oldOrder, created, Timestamp.from(old.plus(30, ChronoUnit.DAYS)), order);
            jdbc.update("""
                    INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                      payment_link_id,provider_reference,amount,currency,provider_code,provider_success,
                      received_at,state,subscription_order_id)
                    SELECT ?,provider_channel,?,?,payment_link_id,?,amount,currency,provider_code,provider_success,
                      ?,'VERIFIED',? FROM subscription_payment_events WHERE id=?
                    """, oldEvent, String.format("%064d", i), 1000L + i, "bank-ref-fair-" + i,
                    created, oldOrder, accepted.eventId());
            jdbc.update("""
                    INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,
                      farm_id,status,expected_amount,paid_amount,currency,created_at)
                    VALUES (?,?,?,?,'RETRYABLE',10000,10000,'VND',?)
                    """, UUID.randomUUID(), oldOrder, oldEvent, farm, created);
        }
        var first = recoveryQueries.candidates(Kind.SETTLEMENT, 50, Duration.ZERO, Duration.ZERO);
        assertThat(first).hasSize(50).noneMatch(candidate -> candidate.eventId().equals(accepted.eventId()));
        first.forEach(candidate -> recovery.failed(recovery.claim(candidate).orElseThrow(),
                "Synthetic persistent application failure"));

        assertThat(recoveryQueries.candidates(Kind.SETTLEMENT, 50, Duration.ZERO, Duration.ZERO))
                .anyMatch(candidate -> candidate.eventId().equals(accepted.eventId()));
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements "
                + "WHERE farm_id=? AND status='RETRYABLE'", Integer.class, farm)).isEqualTo(50);
    }

    @Test void paidEntitlementStillAppliesWhenPayerAccountIsDisabledAfterCheckout() {
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner.getId());
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-disabled-payer", 10000, true, "00"));
        var applied = settlements.apply(accepted.eventId());
        assertThat(applied.state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT recipient FROM email_outbox WHERE idempotency_key=?",
                String.class, "payment-settlement:" + applied.settlementId())).isEqualTo(owner.getEmail());
    }

    @Test void capturesLocationOnlyWhenSettlementIsAppliedAndNeverMovesItOnReplay() {
        jdbc.update("UPDATE farms SET country_code='VN', province_code='15' WHERE id=?", farm);
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-geo", 10000, true, "00"));
        assertThat(jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId())).isNull();

        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        String country = jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId());
        String province = jdbc.queryForObject("SELECT province_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId());
        Instant appliedAt = jdbc.queryForObject("SELECT applied_at FROM subscription_payment_settlements WHERE payment_event_id=?",
                Instant.class, accepted.eventId());
        assertThat(country).isEqualTo("VN");
        assertThat(province).isEqualTo("15");

        jdbc.update("UPDATE farms SET country_code='TH', province_code=NULL WHERE id=?", farm);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId())).isEqualTo("VN");
        assertThat(jdbc.queryForObject("SELECT province_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId())).isEqualTo("15");
        assertThat(jdbc.queryForObject("SELECT applied_at FROM subscription_payment_settlements WHERE payment_event_id=?",
                Instant.class, accepted.eventId())).isEqualTo(appliedAt);
    }

    @Test void foreignSettlementHasCountrySnapshotWithoutVietnameseProvince() {
        jdbc.update("UPDATE farms SET country_code='TH', province_code=NULL WHERE id=?", farm);
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-th-geo", 10000, true, "00"));
        settlements.apply(accepted.eventId());
        assertThat(jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId())).isEqualTo("TH");
        assertThat(jdbc.queryForObject("SELECT province_code_at_apply FROM subscription_payment_settlements WHERE payment_event_id=?",
                String.class, accepted.eventId())).isNull();
    }

    @Test void databaseRejectsMissingSnapshotCountryWithVietnameseProvince() {
        jdbc.update("UPDATE farms SET country_code='VN', province_code='15' WHERE id=?", farm);
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-null-country", 10000, true, "00"));
        settlements.apply(accepted.eventId());
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_payment_settlements SET country_code_at_apply=NULL "
                + "WHERE payment_event_id=?", accepted.eventId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void settlementWaitingForFarmMustNotHoldTheOrderNeededByReconciliation() throws Exception {
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-lock-order", 10000, true, "00"));
        CountDownLatch farmLocked = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        var application = executor.submit(() -> {
            if (!farmLocked.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Farm lock fixture timed out");
            return settlements.apply(accepted.eventId());
        });
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                farmLocked.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                boolean blocked = false;
                while (System.nanoTime() < deadline) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                            """, Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); }
                    catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Lock-order fixture interrupted", exception);
                    }
                }
                assertThat(blocked).as("Settlement reached the held farm lock").isTrue();
                // Same farm -> order order as reconciliation. NOWAIT proves the worker
                // has not taken this order while waiting, without manufacturing a deadlock.
                assertThat(jdbc.queryForObject("SELECT id FROM subscription_orders WHERE id=? AND farm_id=? FOR UPDATE NOWAIT",
                        UUID.class, order, farm)).isEqualTo(order);
            });
            assertThat(application.get(10, TimeUnit.SECONDS).state()).isEqualTo("APPLIED");
            assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE source_order_id=?",
                    Integer.class, order)).isEqualTo(1);
        } finally {
            farmLocked.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("Owned settlement worker stopped").isTrue();
        }
    }

    @Test void settlementWaitsForConcurrentFarmLocationCommitBeforeSnapshot() throws Exception {
        jdbc.update("UPDATE farms SET country_code='VN', province_code='15' WHERE id=?", farm);
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-location-race", 10000, true, "00"));
        CountDownLatch locationLocked = new CountDownLatch(1);
        CountDownLatch releaseLocation = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var location = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                jdbc.update("UPDATE farms SET country_code='TH', province_code=NULL WHERE id=?", farm);
                locationLocked.countDown();
                try {
                    if (!releaseLocation.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Location test timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Location test interrupted", exception);
                }
            }));
            assertThat(locationLocked.await(5, TimeUnit.SECONDS)).isTrue();
            CountDownLatch applyStarted = new CountDownLatch(1);
            var application = executor.submit(() -> {
                applyStarted.countDown();
                return settlements.apply(accepted.eventId());
            });
            assertThat(applyStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> application.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            releaseLocation.countDown();
            location.get(10, TimeUnit.SECONDS);
            assertThat(application.get(10, TimeUnit.SECONDS).state()).isEqualTo("APPLIED");
            assertThat(jdbc.queryForObject("SELECT country_code_at_apply FROM subscription_payment_settlements "
                    + "WHERE payment_event_id=?", String.class, accepted.eventId())).isEqualTo("TH");
            assertThat(jdbc.queryForObject("SELECT province_code_at_apply FROM subscription_payment_settlements "
                    + "WHERE payment_event_id=?", String.class, accepted.eventId())).isNull();
        } finally {
            releaseLocation.countDown();
            executor.shutdownNow();
        }
    }

    @Test void countsOnlyAppliedSubscriptionPaymentsAtTheirSnapshotLocation() {
        jdbc.update("UPDATE farms SET country_code='VN', province_code='15' WHERE id=?", farm);
        Instant from = Instant.now().minusSeconds(60);
        Instant to = Instant.now().plusSeconds(60);
        long worldBefore = amountFor(regionalStats.regions("world", from, to), "VN");
        long vnBefore = amountFor(regionalStats.regions("vn", from, to), "15");
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-regions", 10000, true, "00"));

        assertThat(amountFor(regionalStats.regions("world", from, to), "VN")).isEqualTo(worldBefore);
        assertThat(amountFor(regionalStats.regions("vn", from, to), "15")).isEqualTo(vnBefore);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(amountFor(regionalStats.regions("world", from, to), "VN")).isEqualTo(worldBefore + 10000);
        assertThat(amountFor(regionalStats.regions("vn", from, to), "15")).isEqualTo(vnBefore + 10000);

        jdbc.update("UPDATE farms SET country_code='TH', province_code=NULL WHERE id=?", farm);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(amountFor(regionalStats.regions("world", from, to), "VN")).isEqualTo(worldBefore + 10000);
        assertThat(amountFor(regionalStats.regions("vn", from, to), "15")).isEqualTo(vnBefore + 10000);
    }

    @Test void keepsRevenueOnlyRegionAndLegacyPaymentsInUnknown() {
        jdbc.update("UPDATE farms SET country_code='NZ', province_code=NULL WHERE id=?", farm);
        Instant from = Instant.now().minusSeconds(60);
        Instant to = Instant.now().plusSeconds(60);
        long nzBefore = amountFor(regionalStats.regions("world", from, to), "NZ");
        long nzFarmsBefore = farmCountFor(regionalStats.regions("world", from, to), "NZ") - 1;
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-region-only", 10000, true, "00"));
        settlements.apply(accepted.eventId());
        jdbc.update("UPDATE farms SET country_code='VN' WHERE id=?", farm);
        var afterMove = regionalStats.regions("world", from, to);
        assertThat(farmCountFor(afterMove, "NZ")).isEqualTo(nzFarmsBefore);
        assertThat(amountFor(afterMove, "NZ")).isEqualTo(nzBefore + 10000);

        long unknownBefore = amountFor(afterMove, "UNKNOWN");
        long vnUnknownBefore = amountFor(regionalStats.regions("vn", from, to), "UNKNOWN");
        jdbc.update("UPDATE subscription_payment_settlements SET country_code_at_apply=NULL, province_code_at_apply=NULL "
                + "WHERE payment_event_id=?", accepted.eventId());
        assertThat(amountFor(regionalStats.regions("world", from, to), "UNKNOWN"))
                .isEqualTo(unknownBefore + 10000);
        assertThat(amountFor(regionalStats.regions("world", from, to), "NZ")).isEqualTo(nzBefore);
        assertThat(amountFor(regionalStats.regions("vn", from, to), "UNKNOWN")).isEqualTo(vnUnknownBefore);
    }

    @Test void paymentRevenueUsesHalfOpenAppliedAtWindow() {
        jdbc.update("UPDATE farms SET country_code='VN', province_code='15' WHERE id=?", farm);
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-revenue-window", 10000, true, "00"));
        settlements.apply(accepted.eventId());
        Instant from = Instant.parse("2040-01-01T00:00:00Z");
        Instant to = Instant.parse("2040-02-01T00:00:00Z");
        long baseline = amountFor(regionalStats.regions("vn", from, to), "15");
        jdbc.update("UPDATE subscription_payment_settlements SET applied_at=? WHERE payment_event_id=?",
                Timestamp.from(to), accepted.eventId());
        assertThat(amountFor(regionalStats.regions("vn", from, to), "15")).isEqualTo(baseline);
        jdbc.update("UPDATE subscription_payment_settlements SET applied_at=? WHERE payment_event_id=?",
                Timestamp.from(from), accepted.eventId());
        assertThat(amountFor(regionalStats.regions("vn", from, to), "15")).isEqualTo(baseline + 10000);
    }

    private long amountFor(List<RegionalStatsResponse.Item> items, String code) {
        return items.stream().filter(item -> code.equals(item.code()))
                .mapToLong(item -> item.subscriptionRevenueVnd()).findFirst().orElse(0);
    }

    private long farmCountFor(List<RegionalStatsResponse.Item> items, String code) {
        return items.stream().filter(item -> code.equals(item.code()))
                .mapToLong(item -> item.totalFarms()).findFirst().orElse(0);
    }

    @Test void appliedSettlementDoesNotBlockTheNextSubscriptionOrder() {
        secondPlan = UUID.randomUUID();
        OwnerPlanPaymentFixture.plan(jdbc, secondPlan, "SETTLE_NEXT_" + secondPlan.toString().substring(0, 8),
                "Second", 20_000);

        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-next", 10000, true, "00"));
        settlements.apply(accepted.eventId());

        var next = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(secondPlan, 0L, Operation.CHANGE, 50));

        assertThat(next.operation()).isEqualTo(Operation.CHANGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "EXPIRED", "FAILED"})
    void terminalUnpaidProviderEvidenceAllowsANewCheckout(String providerStatus) {
        jdbc.update("UPDATE subscription_orders SET status='RECONCILIATION_REQUIRED',provider_link=NULL WHERE id=?", order);
        var ticket = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", providerStatus, 0, 10000, null));
        var next = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50));
        assertThat(next.id()).isNotEqualTo(order);
        assertThat(ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return")).send()).isFalse();
    }

    @Test void latePaidObservationAfterResolvedCheckoutRetainsRecoveryEvidence() {
        jdbc.update("UPDATE subscription_orders SET status='RECONCILIATION_REQUIRED',provider_link=NULL WHERE id=?", order);
        var ticket = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", "EXPIRED", 0, 10000, null));
        orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50));

        var partial = ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", "UNDERPAID", 1000, 9000, null));
        assertThat(partial.observation().amountPaid()).isEqualTo(1000);
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NOT NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
        var recovered = ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", "PAID", 10000, 0, "bank-ref-late-recovery"));
        assertThat(recovered.observation().status()).isEqualTo("PAID");
        var accepted = settlements.accept("test-channel", PayOsPaymentEvidence.recovered(recovered.observation()));
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
    }

    @Test void terminalObservationWithPartialPaymentDoesNotResolveCheckout() {
        var ticket = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", "CANCELLED", 1000, 9000, null));
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50))).isInstanceOf(AppException.class);
    }

    @Test void terminalObservationCannotDiscardAnAlreadyVerifiedPayment() {
        var accepted = settlements.accept("test-channel", event(providerCode(), "bank-ref-terminal-verified", 10000, true, "00"));
        var ticket = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        ledger.recordObservation(ticket, new Observation(providerCode(), 10000,
                "pay-link", "EXPIRED", 0, 10000, null));
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50))).isInstanceOf(AppException.class);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        jdbc.update("UPDATE owner_plan_terms SET expires_at=? WHERE source_order_id=?",
                Timestamp.from(Instant.now().plus(Duration.ofDays(3))), order);
        assertThat(orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.RENEW)).operation()).isEqualTo(Operation.RENEW);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATING", "RECONCILIATION_REQUIRED"})
    void appliedUncertainDispatchReleasesNextOrderWithoutLosingReplay(String dispatchStatus) {
        var originalTicket = ledger.begin(farm, order, "test-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        jdbc.update("UPDATE subscription_orders SET status=?,provider_link=NULL WHERE id=?", dispatchStatus, order);
        var payment = event(providerCode(), "bank-ref-uncertain-" + dispatchStatus, 10000, true, "00");
        var accepted = settlements.accept("test-channel", payment);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");

        jdbc.update("UPDATE owner_plan_terms SET expires_at=? WHERE source_order_id=?",
                Timestamp.from(Instant.now().plus(Duration.ofDays(3))), order);
        var next = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.RENEW));
        assertThat(next.operation()).isEqualTo(Operation.RENEW);
        assertThat(next.id()).isNotEqualTo(order);

        // A delayed create-link completion must not resurrect the paid order's uniqueness lock.
        ledger.complete(originalTicket, new PaymentLink(originalTicket.request().orderCode(),
                10000, "pay-link", URI.create("https://pay.payos.vn/web/pay-link"), "qr"));
        assertThat(settlements.accept("test-channel", payment).eventId()).isEqualTo(accepted.eventId());
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE farm_id=?",
                Integer.class, farm)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATING", "RECONCILIATION_REQUIRED"})
    void unappliedUncertainDispatchStillBlocksNextOrder(String dispatchStatus) {
        jdbc.update("UPDATE subscription_orders SET status=?,provider_link=NULL WHERE id=?", dispatchStatus, order);
        var accepted = settlements.accept("test-channel",
                event(providerCode(), "bank-ref-unapplied-" + dispatchStatus, 10000, true, "00"));
        assertThat(accepted.state()).isEqualTo("VERIFIED");
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50)))
                .isInstanceOf(AppException.class);
    }

    @Test void failedSettlementTransactionDoesNotReleaseTheOrderLock() {
        jdbc.update("UPDATE subscription_orders SET status='RECONCILIATION_REQUIRED',provider_link=NULL WHERE id=?", order);
        var accepted = settlements.accept("test-channel",
                event(providerCode(), "bank-ref-rollback-resolution", 10000, true, "00"));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            settlements.apply(accepted.eventId());
            throw new IllegalStateException("synthetic transaction rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("synthetic transaction rollback");
        assertThat(jdbc.queryForObject("SELECT settlement_applied_at IS NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("VERIFIED_PENDING_APPLY");
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50)))
                .isInstanceOf(AppException.class);
    }

    @Test void resolutionMigrationBackfillsOnlyAppliedEvidenceAndKeepsUnpaidUnique() throws Exception {
        String schema = "settlement_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        jdbc.execute("CREATE SCHEMA " + schema);
        try {
            jdbc.execute("CREATE TABLE " + schema + ".subscription_orders(id UUID PRIMARY KEY,farm_id UUID,status TEXT)");
            jdbc.execute("CREATE TABLE " + schema + ".subscription_payment_settlements(subscription_order_id UUID,status TEXT,applied_at TIMESTAMPTZ)");
            jdbc.execute("CREATE UNIQUE INDEX uq_subscription_order_unresolved ON " + schema
                    + ".subscription_orders(farm_id) WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')");
            UUID applied = UUID.randomUUID();
            UUID unapplied = UUID.randomUUID();
            UUID appliedFarm = UUID.randomUUID();
            UUID unpaidFarm = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".subscription_orders VALUES (?,?,'CREATING'),(?,?,'RECONCILIATION_REQUIRED')",
                    applied, appliedFarm, unapplied, unpaidFarm);
            jdbc.update("INSERT INTO " + schema + ".subscription_payment_settlements VALUES (?,'APPLIED',NULL),(?,'RETRYABLE',NULL)",
                    applied, unapplied);
            try (var connection = source.getConnection()) {
                // SET LOCAL is restored by rollback; do not leak the fixture schema into the pool.
                connection.setAutoCommit(false);
                try {
                    try (var statement = connection.createStatement()) { statement.execute("SET LOCAL search_path TO " + schema); }
                    ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V97__applied_payment_order_resolution.sql"));
                    connection.commit();
                } finally { connection.rollback(); connection.setAutoCommit(true); }
            }
            assertThat(jdbc.queryForObject("SELECT settlement_applied_at IS NOT NULL FROM " + schema
                    + ".subscription_orders WHERE id=?", Boolean.class, applied)).isTrue();
            assertThat(jdbc.queryForObject("SELECT settlement_applied_at IS NULL FROM " + schema
                    + ".subscription_orders WHERE id=?", Boolean.class, unapplied)).isTrue();
            assertThatCode(() -> jdbc.update("INSERT INTO " + schema + ".subscription_orders(id,farm_id,status) VALUES (?,?,'PREPARED')",
                    UUID.randomUUID(), appliedFarm)).doesNotThrowAnyException();
            assertThatThrownBy(() -> jdbc.update("INSERT INTO " + schema
                    + ".subscription_orders(id,farm_id,status) VALUES (?,?,'PREPARED')", UUID.randomUUID(), unpaidFarm))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            assertThat(schema).matches("settlement_upgrade_[a-f0-9]{32}");
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test void durableCheckoutResolutionUpgradeKeepsLateEvidenceWritable() throws Exception {
        String schema = "checkout_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        try {
            jdbc.execute("CREATE TABLE " + schema + ".subscription_orders(id UUID PRIMARY KEY,farm_id UUID,status TEXT,"
                    + "settlement_applied_at TIMESTAMPTZ,provider_observation JSONB,reconciliation_checked_at TIMESTAMPTZ)");
            jdbc.execute("CREATE UNIQUE INDEX uq_subscription_order_unresolved ON " + schema
                    + ".subscription_orders(farm_id) WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')");
            UUID resolved = UUID.randomUUID();
            UUID partial = UUID.randomUUID();
            UUID resolvedFarm = UUID.randomUUID();
            UUID partialFarm = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".subscription_orders(id,farm_id,status,provider_observation) VALUES "
                    + "(?,?,'RECONCILIATION_REQUIRED','{\"status\":\"EXPIRED\",\"amount\":10000,\"amountPaid\":0,\"amountRemaining\":10000}'),"
                    + "(?,?,'RECONCILIATION_REQUIRED','{\"status\":\"CANCELLED\",\"amount\":10000,\"amountPaid\":1000,\"amountRemaining\":9000}')",
                    resolved, resolvedFarm, partial, partialFarm);
            try (var connection = source.getConnection()) {
                connection.setAutoCommit(false);
                try {
                    try (var statement = connection.createStatement()) { statement.execute("SET LOCAL search_path TO " + schema); }
                    ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V98__terminal_unpaid_checkout_resolution.sql"));
                    ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V99__durable_checkout_resolution.sql"));
                    connection.commit();
                } finally { connection.rollback(); connection.setAutoCommit(true); }
            }
            assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NOT NULL FROM " + schema
                    + ".subscription_orders WHERE id=?", Boolean.class, resolved)).isTrue();
            assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NULL FROM " + schema
                    + ".subscription_orders WHERE id=?", Boolean.class, partial)).isTrue();
            jdbc.update("INSERT INTO " + schema + ".subscription_orders(id,farm_id,status) VALUES (?,?,'PREPARED')",
                    UUID.randomUUID(), resolvedFarm);
            assertThatCode(() -> jdbc.update("UPDATE " + schema
                    + ".subscription_orders SET provider_observation='{\"status\":\"PAID\",\"amount\":10000,\"amountPaid\":10000,\"amountRemaining\":0}' WHERE id=?",
                    resolved)).doesNotThrowAnyException();
            assertThatThrownBy(() -> jdbc.update("INSERT INTO " + schema
                    + ".subscription_orders(id,farm_id,status) VALUES (?,?,'PREPARED')", UUID.randomUUID(), partialFarm))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            assertThat(schema).matches("checkout_upgrade_[a-f0-9]{32}");
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    private long providerCode() {
        return jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order);
    }

    private VerifiedPaymentEvent event(long orderCode, String reference, long amount, boolean success, String providerCode) {
        return new VerifiedPaymentEvent(orderCode, amount, "VND", "pay-link", reference, providerCode, success,
                "2026-09-14 10:20:30", "hash-" + reference);
    }
}
