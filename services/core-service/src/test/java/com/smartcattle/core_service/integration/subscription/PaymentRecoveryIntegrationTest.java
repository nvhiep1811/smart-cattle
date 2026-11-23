package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryCoordinator;
import com.smartcattle.core_service.domain.platform.payment.PaymentRecoveryOperatorService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real PostgreSQL transactions, journals, leases, entitlements and receipt outbox; only provider I/O is synthetic. */
@SpringBootTest(properties = {"app.payments.recovery.batch-size=2", "app.payments.recovery.max-attempts=3",
        "app.payos.reconciliation.min-interval=0s"})
@AutoConfigureMockMvc
class PaymentRecoveryIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentRecoveryService recovery;
    @Autowired PaymentRecoveryOperatorService operators;
    @Autowired PaymentSettlementService settlements;
    @Autowired MockMvc mvc;
    @Autowired JwtService tokens;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm;
    private UUID plan;
    private UUID order;
    private User owner;
    private ServletRequestAttributes attributes;
    private long code;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        plan = UUID.randomUUID();
        String name = "recovery_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Payment recovery test')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) "
                + "SELECT ?,?,id,'ACTIVE',now() FROM service_plans WHERE is_default=true", UUID.randomUUID(), farm);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                + "VALUES (?,?,'Recovery plan',10000,'VND',1,'ACTIVE')", plan, "RECOVERY_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        order = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
        var ticket = dispatch.begin(farm, order, "recovery-merchant", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        code = ticket.request().orderCode();
        dispatch.complete(ticket, new PaymentLink(code, 10000, "recovery-link", URI.create("https://example.test/pay"), "qr"));
        jdbc.update("UPDATE subscription_orders SET dispatched_at=now()-interval '10 minutes' WHERE id=?", order);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        if (attributes != null) attributes.requestCompleted();
        if (farm != null) {
            EntitlementTestFixtures.cleanTerms(jdbc, farm);
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN "
                    + "(SELECT 'payment-settlement:'||id::text FROM subscription_payment_settlements WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM subscription_payment_recovery_audit WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM subscription_payment_recovery WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM subscription_payment_settlements WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_events WHERE subscription_order_id IN "
                    + "(SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM farm_subscription_changes WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscriptions WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        if (owner != null) users.deleteById(owner.getId());
    }

    @Test void missingWebhookIsRecoveredWithoutUserContextAndPublishesOneReceiptOnReplay() {
        var gateway = PaymentGatewayTestFixtures.querying("recovery-merchant", (orderCode, amount) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            return new Observation(orderCode, amount, "recovery-link", "PAID", amount, 0, "recovery-bank-" + order);
        });
        var coordinator = new PaymentRecoveryCoordinator(recovery, gateway, new SimpleMeterRegistry());
        coordinator.scanReconciliations();
        coordinator.scanReconciliations();
        coordinator.scanSettlements();
        coordinator.scanSettlements();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?",
                Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                UUID.class, farm)).isEqualTo(plan);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key IN "
                + "(SELECT 'payment-settlement:'||id::text FROM subscription_payment_settlements WHERE farm_id=?)",
                Integer.class, farm)).isEqualTo(1);
    }

    @Test void latePaymentAfterUnpaidExpiryIsStillRecoveredWithoutAWebhook() {
        var expired = new PaymentRecoveryCoordinator(recovery,
                PaymentGatewayTestFixtures.querying("recovery-merchant", (code, amount) ->
                        new Observation(code, amount, "recovery-link", "EXPIRED", 0, amount, null)),new SimpleMeterRegistry());
        expired.scanReconciliations();
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NOT NULL FROM subscription_orders WHERE id=?",
                Boolean.class,order)).isTrue();
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class,order)).isEqualTo("READY");
        jdbc.update("UPDATE subscription_payment_recovery SET next_attempt_at=now()-interval '1 second' WHERE subscription_order_id=?",order);
        jdbc.update("UPDATE subscription_orders SET reconciliation_checked_at=now()-interval '2 minutes' WHERE id=?",order);
        var paid = new PaymentRecoveryCoordinator(recovery,
                PaymentGatewayTestFixtures.querying("recovery-merchant", (code, amount) ->
                        new Observation(code, amount, "recovery-link", "PAID", amount, 0, "late-bank-"+order)),new SimpleMeterRegistry());
        paid.scanReconciliations();
        paid.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?",Integer.class,order))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",String.class,order))
                .isEqualTo("APPLIED");
    }

    @Test void concurrentClaimsAndExpiredLeaseFenceStaleResponses() throws Exception {
        Candidate candidate = reconcile();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> recovery.claim(candidate));
            var second = executor.submit(() -> recovery.claim(candidate));
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertThat(a.isPresent() ^ b.isPresent()).isTrue();
            var old = a.orElseGet(b::orElseThrow);
            jdbc.update("UPDATE subscription_payment_recovery SET lease_until=now()-interval '1 second',"
                    + "next_attempt_at=now()-interval '1 second' WHERE subscription_order_id=?", order);
            var current = recovery.claim(candidate).orElseThrow();
            assertThat(current.token()).isNotEqualTo(old.token());
            var paid = new Observation(code, 10000, "recovery-link", "PAID", 10000, 0, "recovery-bank-" + order);
            assertThat(recovery.observed(old, paid, PaymentGatewayTestFixtures.recovered(code, 10000,
                    "recovery-link", "recovery-bank-" + order))).isFalse();
            recovery.failed(old, "Stale failure");
            assertThat(jdbc.queryForObject("SELECT lease_token FROM subscription_payment_recovery WHERE subscription_order_id=?",
                    UUID.class, order)).isEqualTo(current.token());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?",
                    Integer.class, order)).isZero();
        }
    }

    @Test void settlementBacksOffParksAndOperatorRequeuePreservesPaidEvidence() {
        var accepted = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 10000,
                "recovery-link", "recovery-bank-" + order));
        var candidate = new Candidate(Kind.SETTLEMENT, farm, order, accepted.eventId());
        jdbc.update("UPDATE subscription_orders SET offer=jsonb_set(offer,'{billingPeriodMonths}','0'::jsonb) WHERE id=?", order);
        var coordinator = coordinator();
        for (int attempt = 1; attempt <= 3; attempt++) {
            coordinator.scanSettlements();
            assertThat(recovery.claim(candidate)).isEmpty();
            if (attempt < 3) {
                assertThat(jdbc.queryForObject("SELECT next_attempt_at>now() FROM subscription_payment_recovery "
                        + "WHERE subscription_order_id=?", Boolean.class, order)).isTrue();
                due();
            }
        }
        assertThat(recovery.candidates(Kind.SETTLEMENT)).doesNotContain(candidate);
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("OPERATOR_NEEDED");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE id=?",
                String.class, accepted.eventId())).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("SELECT settlement_applied_at FROM subscription_orders WHERE id=?",
                Object.class, order)).isNull();
        long version = jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=?",
                Long.class, order);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        assertThatThrownBy(() -> operators.requeue(Kind.SETTLEMENT, order, version, "Repair completed"))
                .isInstanceOf(AccessDeniedException.class);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", owner.getId());
        authenticateOperator();
        jdbc.update("UPDATE subscription_orders SET offer=jsonb_set(offer,'{billingPeriodMonths}','1'::jsonb) WHERE id=?", order);
        operators.requeue(Kind.SETTLEMENT, order, version, "Repair completed");
        assertThatThrownBy(() -> operators.requeue(Kind.SETTLEMENT, order, version, "Stale operator action"))
                .isInstanceOf(RuntimeException.class);
        recovery.settle(recovery.claim(candidate).orElseThrow());
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT total_attempt_count FROM subscription_payment_recovery WHERE subscription_order_id=?",
                Integer.class, order)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_recovery_audit WHERE subscription_order_id=?",
                Integer.class, order)).isEqualTo(1);
    }

    @Test void partialPaidObservationCannotSettleAndIsRetriedInsteadOfDroppingEvidence() {
        var coordinator = new PaymentRecoveryCoordinator(recovery, PaymentGatewayTestFixtures.querying("recovery-merchant",
                (code, amount) -> new Observation(code, amount, "recovery-link", "PAID", 9000, 1000, "partial")),
                new SimpleMeterRegistry());
        coordinator.scanReconciliations();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE farm_id=?",
                Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("READY");
        assertThat(recovery.claim(reconcile())).isEmpty();
    }

    @Test void ambiguousPaidLookupIsStoredAndParkedWithoutFabricatingTransferEvidence() {
        var first = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 4000,
                "recovery-link", "bank-A-" + order));
        var coordinator = new PaymentRecoveryCoordinator(recovery, PaymentGatewayTestFixtures.querying("recovery-merchant",
                (code, amount) -> new Observation(code, amount, "recovery-link", "PAID", 10000, 0, null)),
                new SimpleMeterRegistry());
        coordinator.scanReconciliations();
        assertThat(jdbc.queryForObject("SELECT provider_observation->>'status' FROM subscription_orders WHERE id=?",
                String.class, order)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("OPERATOR_NEEDED");
        assertThat(jdbc.queryForObject("SELECT amount FROM subscription_payment_events WHERE id=?", Long.class, first.eventId())).isEqualTo(4000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?", Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE subscription_order_id=?", Integer.class, order)).isZero();
    }

    @Test void operatorRequeueReopensOnlyAnEligibleOrdinaryParkedSettlement() {
        var accepted = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 10000,
                "recovery-link", "recovery-bank-" + order));
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        coordinator().scanSettlements();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("REQUIRES_RECONCILIATION");
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", farm);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", owner.getId());
        authenticateOperator();
        long version = jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=?",
                Long.class, order);
        operators.requeue(Kind.SETTLEMENT, order, version, "Farm restored; verified payment reviewed");
        assertThat(recovery.candidates(Kind.SETTLEMENT)).contains(new Candidate(Kind.SETTLEMENT, farm, order, accepted.eventId()));
        coordinator().scanSettlements();
        coordinator().scanSettlements();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "payment-settlement:" + accepted.settlementId())).isEqualTo(1);
    }

    @Test void operatorRequeueRevalidatesTokenEpochAfterWaitingForFarmLock() throws Exception {
        var accepted = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 10000,
                "recovery-link", "epoch-bank-" + order));
        var candidate = new Candidate(Kind.SETTLEMENT, farm, order, accepted.eventId());
        var claim = recovery.claim(candidate).orElseThrow();
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        recovery.settle(claim);
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", farm);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", owner.getId());
        long version = jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=?",
                Long.class, order);
        String token = "Bearer " + tokens.generateToken(owner);
        String address = "2001:db8:" + farm.toString().replace("-", "").substring(0, 24).replaceAll("(.{4})(?!$)", "$1:");
        var result = new AtomicReference<Future<Integer>>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                result.set(executor.submit(() -> mvc.perform(post("/admin/payments/recovery/SETTLEMENT/" + order + "/retry")
                        .with(request -> { request.setRemoteAddr(address); return request; })
                        .header("Authorization", token).contentType("application/json")
                        .content("{\"expectedVersion\":" + version + ",\"reason\":\"Reviewed restored farm\"}"))
                        .andReturn().getResponse().getStatus()));
                awaitFinancialLock(blocker, result.get());
                // Role/enabled are unchanged: only the authenticated token origin becomes stale.
                jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", owner.getId());
            });
            assertThat(result.get().get(15, TimeUnit.SECONDS)).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?", String.class, order)).isEqualTo("OPERATOR_NEEDED");
        assertThat(jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=?", Long.class, order)).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_recovery_audit WHERE subscription_order_id=?", Integer.class, order)).isZero();
    }

    @Test void abandonedFinalAttemptParksAfterLeaseExpiryRatherThanRetryingForever() {
        for (int i = 0; i < 3; i++) {
            assertThat(recovery.claim(reconcile())).isPresent();
            jdbc.update("UPDATE subscription_payment_recovery SET lease_until=now()-interval '1 second',"
                    + "next_attempt_at=now()-interval '1 second' WHERE subscription_order_id=?", order);
        }
        assertThat(recovery.claim(reconcile())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("OPERATOR_NEEDED");
    }

    @Test void failingBoundedBatchDoesNotStarveNewPayment() {
        var accepted = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 10000,
                "recovery-link", "recovery-bank-" + order));
        for (int i = 0; i < 2; i++) {
            UUID olderOrder = UUID.randomUUID();
            UUID event = UUID.randomUUID();
            Timestamp earlier = Timestamp.from(Instant.now().minusSeconds(3600 + i));
            jdbc.update("""
                    INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                      operation,offer,status,created_at,expires_at)
                    SELECT ?,farm_id,actor_id,?,plan_id,plan_version,operation,
                      jsonb_set(offer,'{billingPeriodMonths}','0'::jsonb),'EXPIRED',?,expires_at
                    FROM subscription_orders WHERE id=?
                    """, olderOrder, "recovery-fair-" + olderOrder, earlier, order);
            jdbc.update("""
                    INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                      payment_link_id,provider_reference,amount,currency,provider_code,provider_success,
                      received_at,state,subscription_order_id)
                    SELECT ?,provider_channel,?,?,payment_link_id,?,amount,currency,provider_code,provider_success,
                      ?,'VERIFIED',? FROM subscription_payment_events WHERE id=?
                    """, event, String.format("%064d", i), code + 100 + i, "recovery-fair-" + olderOrder,
                    earlier, olderOrder, accepted.eventId());
            jdbc.update("""
                    INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,
                      farm_id,status,expected_amount,paid_amount,currency,created_at)
                    VALUES (?,?,?,?,'RETRYABLE',10000,10000,'VND',?)
                    """, UUID.randomUUID(), olderOrder, event, farm, earlier);
        }
        assertThat(recovery.candidates(Kind.SETTLEMENT)).hasSize(2)
                .noneMatch(candidate -> candidate.eventId().equals(accepted.eventId()));
        var coordinator = coordinator();
        coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("VERIFIED_PENDING_APPLY");
        coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_recovery r "
                + "JOIN subscription_orders o ON o.id=r.subscription_order_id WHERE o.farm_id=? "
                + "AND r.state='READY' AND r.next_attempt_at>now()", Integer.class, farm)).isEqualTo(2);
    }

    @Test void corruptOldRequestIsParkedWithoutAProviderCallOrInfiniteClaimRollback() {
        jdbc.update("UPDATE subscription_orders SET provider_request=jsonb_set(provider_request,'{amount}',"
                + "'\"not-a-number\"'::jsonb) WHERE id=?", order);
        assertThat(recovery.claim(reconcile())).isEmpty();
        assertThat(recovery.candidates(Kind.RECONCILIATION)).doesNotContain(reconcile());
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("OPERATOR_NEEDED");
    }

    @Test void backgroundLeaseBlocksManualReconciliationEvenWithoutCooldown() {
        assertThat(recovery.claim(reconcile())).isPresent();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        RequestContextHolder.setRequestAttributes(attributes);
        assertThatThrownBy(() -> dispatch.beginReconciliation(farm, order)).isInstanceOf(AppException.class)
                .hasMessageContaining("cooling down");
        jdbc.update("UPDATE subscription_payment_recovery SET lease_until=now()-interval '1 second' "
                + "WHERE subscription_order_id=?", order);
        assertThat(dispatch.beginReconciliation(farm, order).channel()).isEqualTo("recovery-merchant");
    }

    @Test void operatorHttpRetryRequiresAuthenticationRoleReasonAndCurrentVersion() throws Exception {
        var accepted = settlements.accept("recovery-merchant", PaymentGatewayTestFixtures.recovered(code, 10000,
                "recovery-link", "recovery-bank-" + order));
        var candidate = new Candidate(Kind.SETTLEMENT, farm, order, accepted.eventId());
        for (int i = 0; i < 3; i++) {
            recovery.failed(recovery.claim(candidate).orElseThrow(), "Operator review required");
            if (i < 2) due();
        }
        long version = jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=?",
                Long.class, order);
        mvc.perform(get("/admin/payments/recovery").param("kind", "SETTLEMENT")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/payments/recovery").param("kind", "SETTLEMENT")
                .header("Authorization", "Bearer " + tokens.generateToken(owner))).andExpect(status().isForbidden());
        owner.setPlatformRole(PlatformRole.SUPER_ADMIN);
        owner = users.saveAndFlush(owner);
        String token = "Bearer " + tokens.generateToken(owner);
        mvc.perform(get("/admin/payments/recovery").param("kind", "SETTLEMENT").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].orderId").value(order.toString()))
                .andExpect(jsonPath("$.data[0].version").value(version));
        String path = "/admin/payments/recovery/SETTLEMENT/" + order + "/retry";
        mvc.perform(post(path).header("Authorization", token).contentType("application/json")
                .content("{\"expectedVersion\":" + version + ",\"reason\":\" \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).header("Authorization", token).contentType("application/json")
                .content("{\"expectedVersion\":0,\"reason\":\"Repair reviewed\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post(path).header("Authorization", token).contentType("application/json")
                .content("{\"expectedVersion\":" + version + ",\"reason\":\"  Repair reviewed  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        assertThat(jdbc.queryForObject("SELECT reason FROM subscription_payment_recovery_audit WHERE subscription_order_id=?",
                String.class, order)).isEqualTo("Repair reviewed");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE id=?",
                String.class, accepted.eventId())).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",
                String.class, accepted.settlementId())).isEqualTo("RETRYABLE");
    }

    @Test void operatorRetriesAreRateLimitedBeforeUnboundedDatabaseWork() throws Exception {
        owner.setPlatformRole(PlatformRole.SUPER_ADMIN);
        owner = users.saveAndFlush(owner);
        String token = "Bearer " + tokens.generateToken(owner);
        String path = "/admin/payments/recovery/SETTLEMENT/"+order+"/retry";
        String address = "2001:db8:"+farm.toString().replace("-","").substring(0,24).replaceAll("(.{4})(?!$)","$1:");
        for (int i=0;i<5;i++) {
            mvc.perform(post(path).with(request -> {request.setRemoteAddr(address);return request;})
                    .header("Authorization",token).contentType("application/json")
                    .content("{\"expectedVersion\":0,\"reason\":\"Reviewed\"}"))
                    .andExpect(status().isConflict());
        }
        mvc.perform(post(path).with(request -> {request.setRemoteAddr(address);return request;})
                .header("Authorization",token).contentType("application/json")
                .content("{\"expectedVersion\":0,\"reason\":\"Reviewed\"}"))
                .andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_recovery_audit WHERE subscription_order_id=?",
                Integer.class,order)).isZero();
    }

    private PaymentRecoveryCoordinator coordinator() {
        return new PaymentRecoveryCoordinator(recovery, PaymentGatewayTestFixtures.querying("recovery-merchant",
                (code, amount) -> { throw new AssertionError("Settlement must not query provider"); }), new SimpleMeterRegistry());
    }

    private Candidate reconcile() { return new Candidate(Kind.RECONCILIATION, farm, order, null); }
    private void authenticateOperator() {
        var authentication = new UsernamePasswordAuthenticationToken(owner, null, List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(owner.getId(), owner.getTokenVersion(), owner.getAuthenticationGeneration()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
    private void awaitFinancialLock(int blocker, Future<?> request) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline && !request.isDone()) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                        AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                    """, Boolean.class, blocker))) return;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        }
        throw new AssertionError("Financial command did not reach the held farm lock");
    }
    private void due() {
        jdbc.update("UPDATE subscription_payment_recovery SET next_attempt_at=now()-interval '1 second' "
                + "WHERE subscription_order_id=?", order);
    }
}
