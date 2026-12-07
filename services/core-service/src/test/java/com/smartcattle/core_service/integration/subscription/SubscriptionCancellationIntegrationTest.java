package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationRequest;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionCancellationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionChangeScheduler;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.subscription.changes.scan-delay=PT24H")
@AutoConfigureMockMvc
class SubscriptionCancellationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired SubscriptionChangeScheduler scheduler;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired SubscriptionCancellationService cancellations;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm;
    private UUID subscription;
    private UUID plan;
    private User owner;
    private Instant expiry;
    private final List<UUID> testUsers = new ArrayList<>();

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        if (farm != null) {
            EntitlementTestFixtures.cleanTerms(jdbc, farm);
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "subscription-cancellation:" + farm + ":%");
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN "
                    + "(SELECT 'payment-settlement:' || id FROM subscription_payment_settlements WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN "
                    + "(SELECT 'subscription-change:' || id || ':applied' FROM farm_subscription_changes WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscription_cancellations WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_settlements WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_events WHERE subscription_order_id IN (SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM farm_subscription_changes WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscriptions WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        testUsers.forEach(users::deleteById);
    }

    @BeforeEach void setup() {
        owner = user();
        farm = UUID.randomUUID();
        subscription = UUID.randomUUID();
        plan = UUID.randomUUID();
        // Within the 7-day renewal window so renewal/cancellation race scenarios remain eligible.
        expiry = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Cancellation fixture')", farm);
        membership(owner, "FARM_OWNER");
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                + "VALUES (?,?,'Paid cancellation fixture',10000,'VND',1,'ACTIVE')", plan, "CANCEL_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) "
                + "VALUES (?,?,?,'ACTIVE',?,?)", subscription, farm, plan,
                Timestamp.from(Instant.now().minus(10, ChronoUnit.DAYS)), Timestamp.from(expiry));
    }

    @Test void schedulesOnceWithoutRevokingCurrentTermAndReturnsLifecycle() throws Exception {
        cancel(owner, "request-1", body()).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_CANCELLATION_SCHEDULED"))
                .andExpect(jsonPath("$.data.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.subscriptionId").value(subscription.toString()));
        cancel(owner, "request-1", body()).andExpect(status().isOk());
        cancel(owner, "request-2", body()).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscription_cancellations WHERE farm_id=?",
                Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "subscription-cancellation:" + farm + ":scheduled:%")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE id=?", String.class, subscription))
                .isEqualTo("ACTIVE");
        mvc.perform(get(base() + "/lifecycle").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active.id").value(subscription.toString()))
                .andExpect(jsonPath("$.data.cancellation.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.scheduledChanges").isEmpty());
    }

    @Test void terminalCancellationRejectsNullResolutionAtDatabaseBoundary() throws Exception {
        cancel(owner, "terminal-null-resolution", body()).andExpect(status().isOk());
        for (String terminalStatus : List.of("APPLIED", "SUPERSEDED")) {
            assertThatThrownBy(() -> jdbc.update("""
                    UPDATE farm_subscription_cancellations
                    SET status=?, resolved_at=?, resolution=NULL
                    WHERE farm_id=?
                    """, terminalStatus, Timestamp.from(Instant.now()), farm))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?",
                String.class, farm)).isEqualTo("SCHEDULED");
    }

    @Test void onlyOwnerOfSelectedFarmMayReadOrCancel() throws Exception {
        User worker = user();
        membership(worker, "FIELD_WORKER");
        User outsider = user();
        cancel(worker, "worker", body()).andExpect(status().isForbidden());
        cancel(outsider, "outsider", body()).andExpect(status().isForbidden());
        mvc.perform(get(base() + "/lifecycle").header("Authorization", bearer(worker)))
                .andExpect(status().isForbidden());
        mvc.perform(post(base() + "/cancellation").contentType(APPLICATION_JSON).content(body()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(base() + "/cancellation").header("Authorization", bearer(owner))
                        .header("X-Farm-Id", UUID.randomUUID()).header("Idempotency-Key", "selector")
                        .contentType(APPLICATION_JSON).content(body()))
                .andExpect(status().isBadRequest());
    }

    @Test void rejectsStaleBasisAndInvalidOrExtraFields() throws Exception {
        String good = body();
        cancel(owner, "stale-id", good.replace(subscription.toString(), UUID.randomUUID().toString()))
                .andExpect(status().isConflict());
        cancel(owner, "stale-expiry", good.replace(expiry.toString(), expiry.plusSeconds(1).toString()))
                .andExpect(status().isConflict());
        for (String payload : new String[]{"{}", "null", "[]", good.replace("}", ",\"refund\":true}"),
                good.replace(expiry.toString(), "not-a-time"), good.replace(subscription.toString(), "bad-id")}) {
            cancel(owner, "bad", payload).andExpect(status().isBadRequest());
        }
        mvc.perform(post(base() + "/cancellation").header("Authorization", bearer(owner))
                        .contentType(APPLICATION_JSON).content(good)).andExpect(status().isBadRequest());
    }

    @Test void rejectsExpiredAndDefaultSubscriptions() throws Exception {
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?",
                Timestamp.from(Instant.now().minusSeconds(5)), subscription);
        cancel(owner, "expired", body()).andExpect(status().isConflict());
        jdbc.update("UPDATE farm_subscriptions SET service_plan_id=(SELECT id FROM service_plans WHERE is_default),"
                + "expires_at=NULL WHERE id=?", subscription);
        cancel(owner, "default", body()).andExpect(status().isConflict());
    }

    @Test void activationWaitsUntilDueThenReturnsToDefaultExactlyOnce() throws Exception {
        cancel(owner, "due", body()).andExpect(status().isOk());
        scheduler.scan();
        assertThat(activePlan()).isEqualTo(plan);
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        scheduler.scan();
        scheduler.scan();
        assertThat(jdbc.queryForObject("SELECT is_default FROM service_plans WHERE id=?", Boolean.class, activePlan())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?",
                String.class, farm)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "subscription-cancellation:" + farm + ":%")).isEqualTo(2);
        mvc.perform(get(base() + "/lifecycle").header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.cancellation.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.active.expiresAt").isEmpty());
    }

    @Test void unresolvedCheckoutBlocksCancellationButExpiredLocalOrderDoesNot() throws Exception {
        mvc.perform(post(base() + "/orders").header("Authorization", bearer(owner))
                        .header("Idempotency-Key", "renew").contentType(APPLICATION_JSON)
                        .content("{\"planId\":\"" + plan + "\",\"expectedPlanVersion\":0,\"operation\":\"RENEW\"}"))
                .andExpect(status().isOk());
        cancel(owner, "pending", body()).andExpect(status().isConflict());
        jdbc.update("UPDATE subscription_orders SET created_at=?,expires_at=? WHERE farm_id=?",
                Timestamp.from(Instant.now().minusSeconds(60)), Timestamp.from(Instant.now().minusSeconds(1)), farm);
        cancel(owner, "after-local-expiry", body()).andExpect(status().isOk());
    }

    @Test void paidScheduledChangeIsVisibleAndCannotBeDiscardedByCancellation() throws Exception {
        mvc.perform(post(base() + "/orders").header("Authorization", bearer(owner))
                        .header("Idempotency-Key", "basis").contentType(APPLICATION_JSON)
                        .content("{\"planId\":\"" + plan + "\",\"expectedPlanVersion\":0,\"operation\":\"RENEW\"}"))
                .andExpect(status().isOk());
        UUID orderId = jdbc.queryForObject("SELECT id FROM subscription_orders WHERE farm_id=?", UUID.class, farm);
        jdbc.update("UPDATE subscription_orders SET status='EXPIRED' WHERE id=?", orderId);
        jdbc.update("INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at) "
                        + "VALUES (?,?,?,?,?,?,'SCHEDULED',CURRENT_TIMESTAMP)", UUID.randomUUID(), farm, orderId, plan,
                Timestamp.from(expiry), Timestamp.from(expiry.plus(30, ChronoUnit.DAYS)));
        cancel(owner, "paid-change", body()).andExpect(status().isConflict());
        mvc.perform(get(base() + "/lifecycle").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduledChanges[0].sourceOrderId").value(orderId.toString()));
    }

    @Test void laterVerifiedRenewalSupersedesCancellationAndPreservesPurchasedTerm() throws Exception {
        cancel(owner, "before-renewal", body()).andExpect(status().isOk());
        UUID event = verifiedRenewal();
        settlements.apply(event);
        settlements.apply(event);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE id=?", Timestamp.class, subscription).toInstant())
                .isAfter(expiry);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("SUPERSEDED");
        assertThat(jdbc.queryForObject("SELECT resolution FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("PAYMENT_APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "subscription-cancellation:" + farm + ":%")).isEqualTo(2);
        scheduler.scan();
        assertThat(activePlan()).isEqualTo(plan);
    }

    @Test void verifiedButUnappliedPaymentCannotBeLostByCancellation() throws Exception {
        verifiedRenewal();
        cancel(owner, "verified", body()).andExpect(status().isConflict());
    }

    @Test void concurrentCancellationAndRenewalNeverDiscardPurchasedRights() throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var cancelResult = pool.submit(() -> asOwner(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                try {
                    cancellations.schedule(farm, "race-cancel", new SubscriptionCancellationRequest(subscription, expiry));
                    return "SCHEDULED";
                } catch (AppException conflict) {
                    assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return "CONFLICT";
                }
            }));
            var orderResult = pool.submit(() -> asOwner(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return orders.prepare(farm, "race-renew", new PrepareSubscriptionOrderRequest(plan, 0L, Operation.RENEW)).id();
            }));
            start.countDown();
            assertThat(cancelResult.get(20, TimeUnit.SECONDS)).isIn("SCHEDULED", "CONFLICT");
            UUID orderId = orderResult.get(20, TimeUnit.SECONDS);
            UUID eventId = asOwner(() -> verifyOrder(orderId));
            settlements.apply(eventId);
            assertThat(activePlan()).isEqualTo(plan);
            assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE id=?", Timestamp.class, subscription).toInstant())
                    .isAfter(expiry);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscription_cancellations WHERE farm_id=? AND status='SCHEDULED'",
                    Integer.class, farm)).isZero();
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void concurrentActivationCreatesExactlyOneDefaultSubscription() throws Exception {
        cancel(owner, "two-workers", body()).andExpect(status().isOk());
        Instant due = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> scan = () -> { assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); scheduler.scan(); return null; };
            var first = pool.submit(scan);
            var second = pool.submit(scan);
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                    Integer.class, farm)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm)).isEqualTo("APPLIED");
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void lockedFarmDoesNotKeepCancellationScanWaitingAndIsRetried() throws Exception {
        cancel(owner, "locked-scan", body()).andExpect(status().isOk());
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        var pool = Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                var scan = pool.submit(scheduler::scan);
                assertThatCode(() -> scan.get(4, TimeUnit.SECONDS)).doesNotThrowAnyException();
                assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?",
                        String.class, farm)).isEqualTo("SCHEDULED");
            });
            scheduler.scan();
            assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?",
                    String.class, farm)).isEqualTo("APPLIED");
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void confirmedUnpaidTerminalCheckoutDoesNotBlockCancellation() throws Exception {
        terminalUnpaidRenewal();
        cancel(owner, "terminal", body()).andExpect(status().isOk());
    }

    @Test void partialTerminalPaymentStillBlocksCancellation() throws Exception {
        var intent = terminalUnpaidRenewal();
        dispatch.recordObservation(intent, new Observation(intent.request().orderCode(), 10000,
                "link-" + intent.orderId(), "CANCELLED", 100, 9900));
        cancel(owner, "partial", body()).andExpect(status().isConflict());
    }

    @Test void receiptReplayChecksLiveMembershipAndRejectsDifferentBody() throws Exception {
        cancel(owner, "receipt", body()).andExpect(status().isOk());
        cancel(owner, "receipt", body().replace(subscription.toString(), UUID.randomUUID().toString()))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        cancel(owner, "receipt", body()).andExpect(status().isForbidden());
    }

    @Test void missingDefaultRollsBackAndNextScanRetriesDurably() throws Exception {
        cancel(owner, "retry", body()).andExpect(status().isOk());
        Instant due = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            // Never commit a catalog change shared by other test fixtures.
            tx.setRollbackOnly();
            jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE is_default=true");
            scheduler.scan();
            assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                    .isEqualTo("SCHEDULED");
            assertThat(activePlan()).isEqualTo(plan);
        });
        scheduler.scan();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT is_default FROM service_plans WHERE id=?", Boolean.class, activePlan())).isTrue();
    }

    @Test void latePaymentAfterDefaultActivationRestoresPurchasedTermOnce() throws Exception {
        var intent = terminalUnpaidRenewal();
        cancel(owner, "late-payment", body()).andExpect(status().isOk());
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        scheduler.scan();
        assertThat(jdbc.queryForObject("SELECT is_default FROM service_plans WHERE id=?", Boolean.class, activePlan())).isTrue();
        UUID event = settlements.accept("cancel-test", PaymentGatewayTestFixtures.recovered(intent.request().orderCode(),
                10000, "link-" + intent.orderId(), "late-" + intent.orderId())).eventId();
        settlements.apply(event);
        Instant restoredExpiry = jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Timestamp.class, farm).toInstant();
        settlements.apply(event);
        assertThat(activePlan()).isEqualTo(plan);
        assertThat(restoredExpiry).isAfter(Instant.now().plus(27, ChronoUnit.DAYS));
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Timestamp.class, farm).toInstant()).isEqualTo(restoredExpiry);
    }

    @Test void verifiedPaymentAfterExpirySupersedesWaitingCancellation() throws Exception {
        cancel(owner, "waiting-payment", body()).andExpect(status().isOk());
        UUID event = verifiedRenewal();
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        scheduler.scan();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("SCHEDULED");
        settlements.apply(event);
        assertThat(activePlan()).isEqualTo(plan);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("SUPERSEDED");
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Timestamp.class, farm).toInstant()).isAfter(Instant.now().plus(27, ChronoUnit.DAYS));
    }

    @Test void purchaseInExpiryToDefaultGapCannotDeadlockWithCancellation() throws Exception {
        cancel(owner, "gap", body()).andExpect(status().isOk());
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        jdbc.update("UPDATE farm_subscription_cancellations SET effective_at=? WHERE farm_id=?", Timestamp.from(due), farm);
        UUID orderId = asOwner(() -> orders.prepare(farm, "gap-purchase",
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id());
        assertThat(jdbc.queryForObject("SELECT basis_subscription_id FROM subscription_orders WHERE id=?", UUID.class, orderId)).isNull();
        UUID eventId = asOwner(() -> verifyOrder(orderId));
        scheduler.scan();
        settlements.apply(eventId);
        scheduler.scan();
        settlements.apply(eventId);
        assertThat(activePlan()).isEqualTo(plan);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                Timestamp.class, farm).toInstant()).isAfter(Instant.now().plus(27, ChronoUnit.DAYS));
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE farm_id=?", String.class, farm))
                .isEqualTo("SUPERSEDED");
    }

    private Ticket terminalUnpaidRenewal() throws Exception {
        return asOwner(() -> {
            UUID orderId = orders.prepare(farm, "terminal-order", new PrepareSubscriptionOrderRequest(plan, 0L, Operation.RENEW)).id();
            var intent = dispatch.begin(farm, orderId, "cancel-test", URI.create("https://app.example/cancel"), URI.create("https://app.example/return"));
            dispatch.complete(intent, new PaymentLink(intent.request().orderCode(), 10000,
                    "link-" + orderId, URI.create("https://pay.payos.vn/web/test"), "qr"));
            dispatch.recordObservation(intent, new Observation(intent.request().orderCode(), 10000,
                    "link-" + orderId, "CANCELLED", 0, 10000));
            return intent;
        });
    }

    private <T> T asOwner(Callable<T> action) throws Exception {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        try { return action.call(); }
        finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            attributes.requestCompleted();
        }
    }

    private UUID verifyOrder(UUID orderId) {
        var intent = dispatch.begin(farm, orderId, "cancel-test", URI.create("https://app.example/cancel"), URI.create("https://app.example/return"));
        dispatch.complete(intent, new PaymentLink(intent.request().orderCode(), 10000,
                "link-" + orderId, URI.create("https://pay.payos.vn/web/test"), "qr"));
        return settlements.accept("cancel-test", PaymentGatewayTestFixtures.recovered(intent.request().orderCode(),
                10000, "link-" + orderId, "ref-" + orderId)).eventId();
    }

    private UUID verifiedRenewal() {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        try {
            UUID orderId = orders.prepare(farm, UUID.randomUUID().toString(),
                    new PrepareSubscriptionOrderRequest(plan, 0L, Operation.RENEW)).id();
            var intent = dispatch.begin(farm, orderId, "cancel-test", URI.create("https://app.example/cancel"), URI.create("https://app.example/return"));
            dispatch.complete(intent, new PaymentLink(intent.request().orderCode(), 10000,
                    "link-" + orderId, URI.create("https://pay.payos.vn/web/test"), "qr"));
            return settlements.accept("cancel-test", PaymentGatewayTestFixtures.recovered(intent.request().orderCode(),
                    10000, "link-" + orderId, "ref-" + orderId)).eventId();
        } finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            attributes.requestCompleted();
        }
    }

    private UUID activePlan() {
        return jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",
                UUID.class, farm);
    }
    private User user() {
        String name = "cancel_" + UUID.randomUUID();
        User created = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        testUsers.add(created.getId());
        return created;
    }
    private void membership(User user, String role) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                UUID.randomUUID(), farm, user.getId(), role);
    }
    private String bearer(User user) { return "Bearer " + jwt.generateToken(user); }
    private String base() { return "/farms/" + farm + "/subscription"; }
    private String body() { return "{\"subscriptionId\":\"" + subscription + "\",\"expectedExpiresAt\":\"" + expiry + "\"}"; }
    private ResultActions cancel(User user, String key, String payload) throws Exception {
        return mvc.perform(post(base() + "/cancellation").header("Authorization", bearer(user))
                .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(payload));
    }
}
