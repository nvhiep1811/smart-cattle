package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;

/** Waits for an observed PostgreSQL lock, not a guessed delay, before committing revocation. */
@SpringBootTest
class SubscriptionAdmissionRaceIntegrationTest {
    private static final URI CANCEL = URI.create("https://app.example/cancel");
    private static final URI RETURN = URI.create("https://app.example/return");
    enum Entry { PREPARE, PREPARE_REPLAY, DISPATCH, DISPATCH_REPLAY, RECONCILE }
    enum Revocation { FARM, MEMBERSHIP, USER, OWNER_ROLE }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService ledger;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm;
    private UUID plan;
    private UUID order;
    private User owner;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        plan = UUID.randomUUID();
        String name = "admission_race_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Admission race')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Paid',10000,'VND',1,'ACTIVE')",
                plan, "RACE_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
    }

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        if (owner != null) users.deleteById(owner.getId());
    }

    @ParameterizedTest @EnumSource(Entry.class)
    void suspensionCommittedDuringLockWaitDeniesAdmission(Entry entry) throws Exception {
        verifyRevocationRace(entry, Revocation.FARM);
    }

    @ParameterizedTest @EnumSource(Entry.class)
    void membershipRevocationCommittedDuringLockWaitDeniesAdmission(Entry entry) throws Exception {
        verifyRevocationRace(entry, Revocation.MEMBERSHIP);
    }

    @ParameterizedTest @EnumSource(Entry.class)
    void accountDisableCommittedDuringLockWaitDeniesAdmission(Entry entry) throws Exception {
        verifyRevocationRace(entry, Revocation.USER);
    }

    @ParameterizedTest @EnumSource(Entry.class)
    void ownerDemotionCommittedDuringLockWaitDeniesAdmission(Entry entry) throws Exception {
        verifyRevocationRace(entry, Revocation.OWNER_ROLE);
    }

    @Test void trustedCompletionAndObservationStillPersistAfterOwnerIsRevoked() throws Exception {
        authenticated(() -> {
            order = prepare();
            var ticket = ledger.begin(farm, order, "race", CANCEL, RETURN);
            jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
            var link = new PaymentLink(ticket.request().orderCode(), 10000, "race-link",
                    URI.create("https://pay.payos.vn/web/race-link"), "qr");
            assertThat(ledger.complete(ticket, link).status()).isEqualTo("PENDING");
            var observation = new Observation(ticket.request().orderCode(), 10000,
                    "race-link", "PAID", 10000, 0);
            assertThat(ledger.recordObservation(ticket, observation).observation().status()).isEqualTo("PAID");
            return null;
        });
    }

    @Test void prepareRejectsOwnerDisabledWhileWaitingForCatalogLock() throws Exception {
        AtomicReference<Future<ErrorCode>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM service_plans WHERE id=? FOR UPDATE", UUID.class, plan);
                pending.set(executor.submit(() -> authenticated(() -> {
                    try { prepare(); return null; }
                    catch (AppException failure) { return failure.getErrorCode(); }
                })));
                awaitLock(blocker, pending.get());
                // Owner-only account disable does not acquire this farm's lock: commit before releasing catalog.
                TransactionTemplate disable = new TransactionTemplate(transactions);
                disable.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                disable.executeWithoutResult(change -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner.getId()));
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    private void verifyRevocationRace(Entry entry, Revocation revocation) throws Exception {
        if (entry != Entry.PREPARE) authenticated(() -> {
            order = prepare();
            if (entry == Entry.RECONCILE || entry == Entry.DISPATCH_REPLAY) {
                var ticket = ledger.begin(farm, order, "race", CANCEL, RETURN);
                if (entry == Entry.DISPATCH_REPLAY) ledger.complete(ticket, new PaymentLink(
                        ticket.request().orderCode(), 10000, "race-link", URI.create("https://pay.payos.vn/web/race-link"), "qr"));
            }
            return null;
        });
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicReference<Future<ErrorCode>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                switch (revocation) {
                    case FARM -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
                    case MEMBERSHIP -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
                    case USER -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner.getId());
                    case OWNER_ROLE -> jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", farm);
                }
                pending.set(executor.submit(() -> authenticated(() -> {
                    try {
                        switch (entry) {
                            case PREPARE, PREPARE_REPLAY -> prepare();
                            case DISPATCH, DISPATCH_REPLAY -> new PaymentDispatchCoordinator(ledger, PaymentGatewayTestFixtures.creating("race", request -> {
                                providerCalls.incrementAndGet();
                                return new PaymentLink(request.orderCode(), request.amount(), "race-link",
                                        URI.create("https://pay.payos.vn/web/race-link"), "qr");
                            }), CANCEL, RETURN).dispatch(farm, order);
                            case RECONCILE -> new PaymentReconciliationCoordinator(ledger, PaymentGatewayTestFixtures.querying("race", (code, amount) -> {
                                providerCalls.incrementAndGet();
                                return new Observation(code, amount, "race-link", "PAID", amount, 0);
                            })).reconcile(farm, order);
                        }
                        return null;
                    } catch (AppException failure) { return failure.getErrorCode(); }
                })));
                awaitLock(blocker, pending.get());
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN);
        }
        assertThat(providerCalls.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, farm))
                .isEqualTo(entry == Entry.PREPARE ? 0 : 1);
        if (order != null) {
            assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order))
                    .isEqualTo(entry == Entry.RECONCILE ? "CREATING" : entry == Entry.DISPATCH_REPLAY ? "PENDING" : "PREPARED");
            assertThat(jdbc.queryForObject("SELECT reconciliation_checked_at FROM subscription_orders WHERE id=?", Object.class, order)).isNull();
        }
    }

    private UUID prepare() {
        return orders.prepare(farm, "race-prepare",
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
    }

    private void awaitLock(int blocker, Future<?> pending) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean blocked = false;
        while (System.nanoTime() < deadline && !pending.isDone()) {
            blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                    Boolean.class, blocker));
            if (blocked) break;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        }
        assertThat(blocked).as("admission must actually wait for this fixture's lock").isTrue();
    }

    private <T> T authenticated(Callable<T> work) throws Exception {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        try { return work.call(); }
        finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            attributes.requestCompleted();
        }
    }
}
