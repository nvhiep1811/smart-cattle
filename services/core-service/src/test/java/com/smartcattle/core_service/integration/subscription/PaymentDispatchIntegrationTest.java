package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.integration.payment.PayOsClientException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class PaymentDispatchIntegrationTest {
    private static final URI CANCEL = URI.create("https://app.example/cancel");
    private static final URI RETURN = URI.create("https://app.example/return");
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService ledger;
    @Autowired PlatformTransactionManager transactionManager;
    private UUID farm;
    private UUID plan;
    private UUID order;
    private User owner;
    private ServletRequestAttributes requestAttributes;

    @BeforeEach void setup() {
        farm = UUID.randomUUID(); plan = UUID.randomUUID();
        String name = "dispatch_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Dispatch test')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Paid',10000,'VND',1,'ACTIVE')",
                plan, "DISPATCH_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        requestAttributes = authenticate();
        order = orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
    }

    private ServletRequestAttributes authenticate() {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        return attributes;
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        if (requestAttributes != null) requestAttributes.requestCompleted();
        if (farm != null) {
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        if (owner != null) users.deleteById(owner.getId());
    }

    private PaymentDispatchCoordinator coordinator(Function<CreateLink, PaymentLink> provider) {
        return new PaymentDispatchCoordinator(ledger, PaymentGatewayTestFixtures.creating("test-channel", provider), CANCEL, RETURN);
    }

    private PaymentReconciliationCoordinator reconciler(BiFunction<Long, Long, Observation> provider) {
        return new PaymentReconciliationCoordinator(ledger, PaymentGatewayTestFixtures.querying("test-channel", provider));
    }

    private Observation observation(long orderCode, long amount, String status) {
        return observation(orderCode, amount, "recovered-link", status);
    }

    private Observation observation(long orderCode, long amount, String linkId, String status) {
        return new Observation(orderCode, amount, linkId, status, 10000, 0);
    }

    private PaymentLink link(CreateLink request) {
        return new PaymentLink(request.orderCode(), request.amount(), "test-link",
                URI.create("https://pay.payos.vn/web/test-link"), "qr-test");
    }

    @Test void reconciliationRejectsCallerTransactionBeforeProviderIo() {
        ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        AtomicInteger calls = new AtomicInteger();
        var provider = reconciler((code, amount) -> {
            calls.incrementAndGet();
            return observation(code, amount, "PENDING");
        });
        var transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> provider.reconcile(farm, order)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside caller transaction");
        assertThat(calls).hasValue(0);
    }

    @Test void ambiguousPreparedOfferCannotAllocateProviderIdentity() {
        jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='UNCONFIGURED',entitlement_policy_snapshot=NULL,entitlement_policy_revision=NULL WHERE id=?", order);
        assertThatThrownBy(() -> ledger.begin(farm, order, "test", CANCEL, RETURN)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PREPARED");
    }

    @Test void schemaOneUndispatchedOrderCannotAllocateProviderIdentity() {
        jdbc.update("""
                UPDATE subscription_orders SET entitlement_policy_snapshot=
                    '{"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":50,"workerSeats":10}}'::jsonb
                WHERE id=?
                """, order);
        assertThatThrownBy(() -> ledger.begin(farm, order, "test", CANCEL, RETURN)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PREPARED");
    }

    @Test void commitsIntentBeforeHttpAndReplaysWithoutSecondDispatch() {
        AtomicInteger calls = new AtomicInteger();
        var coordinator = coordinator(request -> {
            calls.incrementAndGet();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("CREATING");
            assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isEqualTo(request.orderCode());
            assertThat(request.amount()).isEqualTo(10000);
            return link(request);
        });
        assertThatCode(() -> {
            var first = coordinator.dispatch(farm, order);
            assertThat(first.status()).isEqualTo("PENDING");
            assertThat(coordinator.dispatch(farm, order).link()).isEqualTo(first.link());
            assertThat(calls.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm)).isZero();
        }).doesNotThrowAnyException();
    }

    @Test void uncertainOutcomeSurvivesRestartAndLocalExpiryWithoutRedispatch() {
        AtomicInteger calls = new AtomicInteger();
        Function<CreateLink, PaymentLink> failure = request -> { calls.incrementAndGet(); throw new PayOsClientException(PayOsClientException.Reason.UNKNOWN_OUTCOME); };
        assertThatCode(() -> {
            var result = coordinator(failure).dispatch(farm, order);
            assertThat(result.status()).isEqualTo("RECONCILIATION_REQUIRED");
            jdbc.update("UPDATE subscription_orders SET created_at=now()-interval '2 hours', expires_at=now()-interval '1 hour' WHERE id=?", order);
            var restarted = coordinator(failure).dispatch(farm, order);
            assertThat(restarted.token()).isEqualTo(result.token());
            assertThat(restarted.status()).isEqualTo("RECONCILIATION_REQUIRED");
            assertThat(calls.get()).isEqualTo(1);
            assertThatThrownBy(() -> orders.prepare(farm, "replacement", new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)))
                    .isInstanceOf(AppException.class);
        }).doesNotThrowAnyException();
    }

    @Test void committedIntentWithNoResultIsNeverSentAgain() {
        assertThatCode(() -> {
            var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
            assertThat(intent.send()).isTrue();
            var restarted = coordinator(request -> { throw new AssertionError("Duplicate HTTP after restart"); }).dispatch(farm, order);
            assertThat(restarted.send()).isFalse();
            assertThat(restarted.status()).isEqualTo("CREATING");
            assertThat(restarted.request().orderCode()).isEqualTo(intent.request().orderCode());
        }).doesNotThrowAnyException();
    }

    @Test void currentOwnerAndFarmScopeAreRequiredForReplay() {
        assertThatCode(() -> {
            coordinator(this::link).dispatch(farm, order);
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
            assertThatThrownBy(() -> coordinator(this::link).dispatch(farm, order)).isInstanceOf(AppException.class);
        }).doesNotThrowAnyException();
    }

    @Test void changedChannelCannotReuseAnExistingProviderIdentity() {
        assertThatCode(() -> {
            ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
            assertThatThrownBy(() -> ledger.begin(farm, order, "other-channel", CANCEL, RETURN)).isInstanceOf(AppException.class);
        }).doesNotThrowAnyException();
    }

    @Test void concurrentRequestsSendOnlyOnceWhileFirstProviderCallIsBlocked() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        var coordinator = coordinator(request -> {
            calls.incrementAndGet(); entered.countDown();
            try { if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test timeout"); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
            return link(request);
        });
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> {
                var attributes = authenticate();
                try { return coordinator.dispatch(farm, order); }
                finally { attributes.requestCompleted(); RequestContextHolder.resetRequestAttributes(); SecurityContextHolder.clearContext(); }
            });
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            var replay = coordinator.dispatch(farm, order);
            assertThat(replay.send()).isFalse();
            assertThat(replay.status()).isEqualTo("CREATING");
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).status()).isEqualTo("PENDING");
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void invalidCompletionLeavesDurableIntentAndNeverTriggersSecondHttp() {
        AtomicInteger calls = new AtomicInteger();
        var bad = coordinator(request -> {
            calls.incrementAndGet();
            return new PaymentLink(request.orderCode(), request.amount() + 1, "bad", RETURN, "bad");
        });
        assertThatThrownBy(() -> bad.dispatch(farm, order)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("CREATING");
        assertThat(bad.dispatch(farm, order).send()).isFalse();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void lateFailureCannotDowngradeARecordedLink() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        var result = ledger.complete(intent, link(intent.request()));
        assertThat(ledger.uncertain(intent).link()).isEqualTo(result.link());
        assertThat(ledger.uncertain(intent).status()).isEqualTo("PENDING");
    }

    @Test void changedCatalogAndCallbacksDoNotRewriteCommittedRequest() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        jdbc.update("UPDATE service_plans SET price=99000,version=version+1 WHERE id=?", plan);
        var replay = ledger.begin(farm, order, "test-channel", URI.create("https://new.example/cancel"), URI.create("https://new.example/return"));
        assertThat(replay.request()).isEqualTo(intent.request());
        assertThat(replay.request().amount()).isEqualTo(10000);
    }

    @Test void revokedOwnerCannotReplayButInternalCompletionPreservesResult() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
        assertThat(ledger.complete(intent, link(intent.request())).status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> ledger.begin(farm, order, "test-channel", CANCEL, RETURN)).isInstanceOf(AppException.class);
    }

    @Test void foreignOrderAndExpiredLocalOrderNeverReachProvider() {
        AtomicInteger calls = new AtomicInteger();
        var coordinator = coordinator(request -> { calls.incrementAndGet(); return link(request); });
        assertThatThrownBy(() -> coordinator.dispatch(farm, UUID.randomUUID())).isInstanceOf(AppException.class);
        jdbc.update("UPDATE subscription_orders SET created_at=now()-interval '2 hours', expires_at=now()-interval '1 hour' WHERE id=?", order);
        assertThatThrownBy(() -> coordinator.dispatch(farm, order)).isInstanceOf(AppException.class);
        assertThat(calls.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
    }

    @Test void getObservationIsDurableButDoesNotSettleOrActivateTheOrder() {
        ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        var result = reconciler((orderCode, amount) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return observation(orderCode, amount, "PAID");
        }).reconcile(farm, order);
        assertThat(result.status()).isEqualTo("CREATING");
        assertThat(result.observation().status()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT provider_observation->>'status' FROM subscription_orders WHERE id=?", String.class, order))
                .isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT reconciliation_checked_at FROM subscription_orders WHERE id=?", Object.class, order)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void lateProviderCancellationDoesNotDowngradePendingDispatch() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        var pending = ledger.complete(intent, link(intent.request()));
        var result = reconciler((orderCode, amount) -> observation(orderCode, amount, "test-link", "CANCELLED"))
                .reconcile(farm, order);
        assertThat(result.status()).isEqualTo(pending.status());
        assertThat(result.observation().status()).isEqualTo("CANCELLED");
    }

    @Test void aLostCreateResponseIsPaidThroughTheLinkTheProviderStillHolds() {
        var lost = coordinator(request -> { throw new PayOsClientException(PayOsClientException.Reason.UNKNOWN_OUTCOME); })
                .dispatch(farm, order);
        assertThat(lost.status()).isEqualTo("RECONCILIATION_REQUIRED");
        var result = reconciler((orderCode, amount) -> new Observation(orderCode, amount, "a1b2c3", "PENDING", 0, amount))
                .reconcile(farm, order);
        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(result.link().paymentLinkId()).isEqualTo("a1b2c3");
        assertThat(result.link().checkoutUrl()).isEqualTo(URI.create("https://pay.payos.vn/web/a1b2c3"));
        assertThat(result.link().qrCode()).isNull();
    }

    @Test void aLostCreateResponseWhoseProviderOrderEndedGetsNoLink() {
        coordinator(request -> { throw new PayOsClientException(PayOsClientException.Reason.UNKNOWN_OUTCOME); })
                .dispatch(farm, order);
        var result = reconciler((orderCode, amount) -> new Observation(orderCode, amount, "a1b2c3", "EXPIRED", 0, amount))
                .reconcile(farm, order);
        assertThat(result.status()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(result.link()).isNull();
    }

    @Test void unknownProviderObservationKeepsStateAndRecordsAttemptTime() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        var result = reconciler((orderCode, amount) -> { throw new PayOsClientException(PayOsClientException.Reason.UNKNOWN_OUTCOME); })
                .reconcile(farm, order);
        assertThat(result.status()).isEqualTo(intent.status());
        assertThat(result.observation()).isNull();
        assertThat(jdbc.queryForObject("SELECT reconciliation_checked_at FROM subscription_orders WHERE id=?", Object.class, order)).isNotNull();
    }

    @Test void doesNotQueryProviderAgainWithinThePersistedReconciliationCooldown() {
        ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        AtomicInteger calls = new AtomicInteger();
        BiFunction<Long, Long, Observation> provider = (orderCode, amount) -> {
            calls.incrementAndGet();
            return observation(orderCode, amount, "PAID");
        };

        reconciler(provider).reconcile(farm, order);

        assertThatThrownBy(() -> reconciler(provider).reconcile(farm, order))
                .isInstanceOf(AppException.class);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void mismatchedProviderObservationCannotBePersisted() {
        var intent = ledger.begin(farm, order, "test-channel", CANCEL, RETURN);
        assertThatThrownBy(() -> reconciler((orderCode, amount) -> new Observation(
                orderCode + 1, amount, "recovered-link", "PAID", 10000, 0)).reconcile(farm, order))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT provider_observation FROM subscription_orders WHERE id=?", Object.class, order)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo(intent.status());
    }
}
