package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(45)
class WorkerEntitlementIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntitlementUsageRepository usage;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    private final List<Actor> actors = new ArrayList<>();
    private final List<UUID> plans = new ArrayList<>();
    private final List<String> usernames = new ArrayList<>();

    record Actor(String token, UUID farm, UUID user) {}
    record Worker(UUID membership, UUID user, String token, String emailKey) {}

    @BeforeEach void configureOnlyTestPolicy() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        EntitlementTestFixtures.configure(jdbc,
                jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class));
    }

    @AfterEach void cleanOwnedFixtures() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            usernames.forEach(name -> jdbc.update("""
                    DELETE FROM user_status_audit_logs WHERE user_id IN (SELECT id FROM users WHERE username=?)
                        OR actor_id IN (SELECT id FROM users WHERE username=?)
                    """, name, name));
            for (Actor a : actors) {
                jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN (SELECT email_key FROM farm_worker_invitations WHERE farm_id=?)", a.farm());
                for (String table : List.of("farm_worker_invitations", "operations_audit_logs", "farm_entitlement_terms",
                        "farm_subscriptions", "farm_memberships", "sync_change_logs", "sync_farm_counters")) {
                    jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", a.farm());
                }
                jdbc.update("DELETE FROM farms WHERE id=?", a.farm());
                jdbc.update("DELETE FROM users WHERE id=?", a.user());
            }
            usernames.forEach(name -> jdbc.update("DELETE FROM users WHERE username=?", name));
            plans.forEach(id -> jdbc.update("DELETE FROM service_plans WHERE id=?", id));
        });
    }

    @Test void twoCreatesCannotUseLastWorkerSeatTwice() throws Exception {
        Actor a = owner(); policy(a, 1L);
        String first = username(), second = username();
        var results = concurrently(() -> create(a, first), () -> create(a, second));
        assertThat(results.stream().map(response -> response.getStatus()).toList()).containsExactlyInAnyOrder(201, 409);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(countWorkers(a)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username IN (?,?)", Long.class, first, second)).isEqualTo(1);
        assertThat(countInvitations(a)).isEqualTo(1);
        assertThat(countEmails(a)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?", Long.class, a.farm())).isEqualTo(1);
    }

    @Test void rejectedCreationLeavesNoAccountMembershipInvitationOrEmail() throws Exception {
        Actor a = owner(); policy(a, 0L); String name = username();
        var result = create(a, name);
        assertThat(result.getStatus()).isEqualTo(409);
        assertThat(result.getContentAsString()).contains("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Long.class, name)).isZero();
        assertThat(countWorkers(a)).isZero();
        assertThat(countInvitations(a)).isZero();
        assertThat(countEmails(a)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?", Long.class, a.farm())).isZero();
    }

    @Test void acceptingReservedInviteDoesNotAddSeatEvenAfterDowngrade() throws Exception {
        Actor a = owner(); policy(a, 1L);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero(); // owner excluded
        Worker worker = createWorker(a);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        policy(a, 0L);
        assertThat(accept(worker.token()).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT enabled AND email_verified FROM users WHERE id=?", Boolean.class, worker.user())).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?", String.class, worker.emailKey())).isEqualTo("CANCELED");
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, worker.emailKey())).isNull();
        assertThat(accept(worker.token()).getStatus()).isEqualTo(400);
    }

    @Test void validResendPreservesReservationAtZeroCapacityAndRevokesOldToken() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker old = createWorker(a); policy(a, 0L);
        assertThat(resend(a, old).getStatus()).isEqualTo(200);
        Worker replacement = pending(old.membership());
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(accept(old.token()).getStatus()).isEqualTo(400);
        assertThat(accept(replacement.token()).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, old.emailKey())).isNull();
    }

    @Test void expiredInviteFreesSeatWithoutSchedulerAndResendMustReacquireIt() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker expired = createWorker(a); expire(expired);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_memberships WHERE id=?", String.class, expired.membership())).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, expired.user())).isFalse();
        Worker current = createWorker(a);
        var result = resend(a, expired);
        assertThat(result.getStatus()).isEqualTo(409);
        assertThat(result.getContentAsString()).contains("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(countEmails(a)).isEqualTo(2);
        assertThat(accept(expired.token()).getStatus()).isEqualTo(400);
        assertThat(status(a, current, false).getStatus()).isEqualTo(200);
        assertThat(resend(a, expired).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void acceptedWorkerDisableReleasesSeatAndReactivationCannotOverflow() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker first = createWorker(a);
        assertThat(accept(first.token()).getStatus()).isEqualTo(200);
        assertThat(status(a, first, false).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        createWorker(a);
        var result = status(a, first, true);
        assertThat(result.getStatus()).isEqualTo(409);
        assertThat(result.getContentAsString()).contains("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT status FROM farm_memberships WHERE id=?", String.class, first.membership())).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("SELECT version FROM farm_memberships WHERE id=?", Long.class, first.membership())).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void expiredUnacceptedReactivationDoesNotAllocateSeatOrEnableUser() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker first = createWorker(a); expire(first);
        assertThat(status(a, first, false).getStatus()).isEqualTo(200);
        createWorker(a);
        assertThat(status(a, first, true).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, first.user())).isFalse();
        assertThat(resend(a, first).getStatus()).isEqualTo(409);
    }

    @Test void reactivatingValidDisabledReservationRequiresCapacity() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker first = createWorker(a);
        // Historical disabled membership with a still-valid reservation. Public disable now revokes that invitation.
        jdbc.update("UPDATE farm_memberships SET status='DISABLED',version=version+1 WHERE id=?", first.membership());
        policy(a, 0L);
        assertThat(status(a, first, true).getStatus()).isEqualTo(409);
        policy(a, 1L);
        assertThat(status(a, first, true).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void publicDisableReleasesTheReservationAndEnableCannotReviveTheOldActivationToken() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker first = createWorker(a);
        assertThat(status(a, first, false).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        policy(a, 0L);
        assertThat(status(a, first, true).getStatus()).isEqualTo(200); // No activated account or valid reservation adds a seat.
        assertThat(accept(first.token()).getStatus()).isEqualTo(400);
        assertThat(resend(a, first).getStatus()).isEqualTo(409);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, first.user())).isFalse();
    }

    @Test void acceptanceChecksExpiryAfterWaitingForUserLock() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker worker = createWorker(a);
        Instant expires = Instant.now().plusSeconds(3);
        jdbc.update("UPDATE farm_worker_invitations SET token_expires_at=? WHERE membership_id=?", Timestamp.from(expires), worker.membership());
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, worker.user());
                int locker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                var waiting = pool.submit(() -> accept(worker.token()));
                assertThat(awaitBlocked(locker)).as("accept waits for locked user").isTrue();
                try { Thread.sleep(Math.max(1, expires.plusMillis(100).toEpochMilli() - Instant.now().toEpochMilli())); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                return waiting;
            });
            assertThat(result.get(15, TimeUnit.SECONDS).getStatus()).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, worker.user())).isFalse();
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
    }

    @Test void acceptAndResendDoNotDeadlockOrProduceTwoSeats() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker worker = createWorker(a);
        var results = concurrently(() -> accept(worker.token()), () -> resend(a, worker));
        assertThat(results.get(0).getStatus()).isIn(200, 400);
        assertThat(results.get(1).getStatus()).isIn(200, 409);
        assertThat(results.stream().filter(r -> r.getStatus() == 200).count()).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_invitations WHERE membership_id=? AND status='PENDING'", Long.class, worker.membership())).isIn(0L, 1L);
    }

    @Test void acceptAndDisableLeaveNoActiveSeatAfterDisable() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker worker = createWorker(a);
        var results = concurrently(() -> accept(worker.token()), () -> status(a, worker, false));
        assertThat(results.get(0).getStatus()).isIn(200, 400);
        assertThat(results.get(1).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_memberships WHERE id=?", String.class, worker.membership())).isEqualTo("DISABLED");
    }

    @Test void foreignOwnerCannotManageReservationsOrRevealQuota() throws Exception {
        Actor a = owner(), foreign = owner(); policy(a, 1L); Worker worker = createWorker(a); policy(a, 0L);
        Actor forged = new Actor(foreign.token(), a.farm(), foreign.user());
        assertThat(create(forged, username()).getStatus()).isEqualTo(403);
        var result = resend(forged, worker);
        assertThat(result.getStatus()).isEqualTo(403);
        assertThat(result.getContentAsString()).doesNotContain("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void acceptanceWaitsForFarmAndRechecksExpiryAfterFarmWait() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker worker = createWorker(a);
        Instant expires = Instant.now().plusSeconds(3);
        jdbc.update("UPDATE farm_worker_invitations SET token_expires_at=? WHERE membership_id=?", Timestamp.from(expires), worker.membership());
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, a.farm());
                int locker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                var waiting = pool.submit(() -> accept(worker.token()));
                assertThat(awaitBlocked(locker)).as("public acceptance serializes on the farm row").isTrue();
                try { Thread.sleep(Math.max(1, expires.plusMillis(100).toEpochMilli() - Instant.now().toEpochMilli())); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                return waiting;
            });
            assertThat(result.get(15, TimeUnit.SECONDS).getStatus()).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, worker.user())).isFalse();
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
    }

    @Test void createAndExpiredResendCannotBothUseLastSeat() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker expired = createWorker(a); expire(expired);
        String newName = username();
        var results = concurrently(() -> create(a, newName), () -> resend(a, expired));
        assertThat(results.get(0).getStatus()).isIn(201, 409);
        assertThat(results.get(1).getStatus()).isIn(200, 409);
        assertThat(results.stream().filter(r -> r.getStatus() < 300).count()).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(countEmails(a)).isEqualTo(2);
        if (results.get(0).getStatus() == 409) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Long.class, newName)).isZero();
        }
    }

    @Test void twoReactivationsCannotUseLastSeatTwice() throws Exception {
        Actor a = owner(); policy(a, 2L); Worker first = createWorker(a), second = createWorker(a);
        assertThat(accept(first.token()).getStatus()).isEqualTo(200);
        assertThat(accept(second.token()).getStatus()).isEqualTo(200);
        assertThat(status(a, first, false).getStatus()).isEqualTo(200);
        assertThat(status(a, second, false).getStatus()).isEqualTo(200);
        policy(a, 1L);
        var results = concurrently(() -> status(a, first, true), () -> status(a, second, true));
        assertThat(results.stream().map(response -> response.getStatus()).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void cleanupAndExpiredResendDoNotInvertLocksOrReviveOldToken() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker expired = createWorker(a); expire(expired);
        var results = concurrently(() -> { invitations.cleanupExpired(); return 200; }, () -> resend(a, expired).getStatus());
        assertThat(results).containsExactly(200, 200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(accept(expired.token()).getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_invitations WHERE membership_id=? AND status='PENDING'", Long.class, expired.membership())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, expired.emailKey())).isNull();
    }

    @Test void cleanupAndExpiredAcceptanceCannotEnableWorker() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker expired = createWorker(a); expire(expired);
        var results = concurrently(() -> { invitations.cleanupExpired(); return 200; }, () -> accept(expired.token()).getStatus());
        assertThat(results).containsExactly(200, 400);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, expired.user())).isFalse();
    }

    @Test void concurrentDowngradeDoesNotInvalidateReservedAcceptance() throws Exception {
        Actor a = owner(); policy(a, 1L); Worker worker = createWorker(a);
        var results = concurrently(() -> { policy(a, 0L); return 200; }, () -> accept(worker.token()).getStatus());
        assertThat(results).containsExactly(200, 200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(create(a, username()).getStatus()).isEqualTo(409);
    }

    @Test void platformReactivationCannotBypassWorkerCapacityOrMutateAuthStateOnRejection() throws Exception {
        Actor a = owner(), admin = admin(); policy(a, 1L); Worker worker = createWorker(a);
        assertThat(accept(worker.token()).getStatus()).isEqualTo(200);
        assertThat(accountStatus(admin, worker.user(), false).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        createWorker(a);
        long version = jdbc.queryForObject("SELECT row_version FROM users WHERE id=?", Long.class, worker.user());
        long tokenVersion = jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, worker.user());
        var result = accountStatus(admin, worker.user(), true);
        assertThat(result.getStatus()).isEqualTo(409);
        assertThat(result.getContentAsString()).contains("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, worker.user())).isFalse();
        assertThat(jdbc.queryForObject("SELECT row_version FROM users WHERE id=?", Long.class, worker.user())).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, worker.user())).isEqualTo(tokenVersion);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_status_audit_logs WHERE user_id=?", Long.class, worker.user())).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void platformReactivationKeepsValidReservationNeutralAndOwnerOutsideWorkerQuota() throws Exception {
        Actor a = owner(), admin = admin(); policy(a, 1L); Worker worker = createWorker(a); policy(a, 0L);
        assertThat(accountStatus(admin, worker.user(), true).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(accountStatus(admin, a.user(), false).getStatus()).isEqualTo(200);
        assertThat(accountStatus(admin, a.user(), true).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void concurrentPlatformEnableAndCreateCannotAllocateLastSeatTwice() throws Exception {
        Actor a = owner(), admin = admin(); policy(a, 1L); Worker worker = createWorker(a);
        assertThat(accept(worker.token()).getStatus()).isEqualTo(200);
        assertThat(accountStatus(admin, worker.user(), false).getStatus()).isEqualTo(200);
        String newName = username();
        var results = concurrently(() -> accountStatus(admin, worker.user(), true), () -> create(a, newName));
        assertThat(results.get(0).getStatus()).isIn(200, 409);
        assertThat(results.get(1).getStatus()).isIn(201, 409);
        assertThat(results.stream().filter(r -> r.getStatus() < 300).count()).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void globalEnableChecksEveryWorkerFarmAndRollsBackWhenOneHasNoSeat() throws Exception {
        Actor a = owner(), b = owner(), admin = admin(); policy(a, 1L); policy(b, 0L);
        Worker worker = createWorker(a); assertThat(accept(worker.token()).getStatus()).isEqualTo(200);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), b.farm(), worker.user()); // existing/legacy multi-farm account, no new attach API
        assertThat(accountStatus(admin, worker.user(), false).getStatus()).isEqualTo(200);
        var result = accountStatus(admin, worker.user(), true);
        assertThat(result.getStatus()).isEqualTo(409);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, worker.user())).isFalse();
        policy(b, 1L);
        assertThat(accountStatus(admin, worker.user(), true).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void concurrentAccountEnableAndReservedAcceptDoNotInvertFarmUserLocks() throws Exception {
        Actor a = owner(), admin = admin(); policy(a, 1L); Worker worker = createWorker(a); policy(a, 0L);
        var results = concurrently(() -> accountStatus(admin, worker.user(), true), () -> accept(worker.token()));
        assertThat(results.get(0).getStatus()).isIn(200, 409);
        assertThat(results.get(1).getStatus()).isIn(200, 400);
        assertThat(results.stream().filter(r -> r.getStatus() == 200).count()).isEqualTo(1);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test void invitationAcceptanceCannotEnableUnreservedWorkersInAnotherFarm() throws Exception {
        Actor a = owner(), b = owner(); policy(a, 1L); policy(b, 0L);
        Worker worker = createWorker(a);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), b.farm(), worker.user()); // legacy multi-farm binding, not an attach endpoint
        policy(a, 0L); // the existing invitation still reserves its original seat
        var rejected = accept(worker.token());
        assertThat(rejected.getStatus()).isEqualTo(409);
        assertThat(rejected.getContentAsString()).contains("SUBSCRIPTION_LIMIT_EXCEEDED");
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, worker.user())).isFalse();
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isZero();
        policy(b, 1L);
        assertThat(accept(worker.token()).getStatus()).isEqualTo(200);
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    private Actor owner() throws Exception {
        String name = username();
        var response = perform(post("/test/farms"), Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", name));
        assertThat(response.getStatus()).isEqualTo(201);
        JsonNode data = json.readTree(response.getContentAsString()).path("data");
        Actor actor = new Actor(data.path("token").asString(), UUID.fromString(data.at("/user/memberships/0/farmId").asString()),
                UUID.fromString(data.at("/user/id").asString()));
        actors.add(actor); return actor;
    }

    private Actor admin() throws Exception {
        Actor actor = owner();
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", actor.user());
        var user = users.findById(actor.user()).orElseThrow();
        assertThat(user.getPlatformRole()).isEqualTo(PlatformRole.SUPER_ADMIN);
        return new Actor(jwt.generateToken(user), actor.farm(), actor.user());
    }
    private MockHttpServletResponse accountStatus(Actor admin, UUID user, boolean enabled) throws Exception {
        long version = jdbc.queryForObject("SELECT row_version FROM users WHERE id=?", Long.class, user);
        return perform(patch("/admin/users/" + user + "/status").header("Authorization", "Bearer " + admin.token()),
                Map.of("enabled", enabled, "expectedVersion", version, "reason", "quota test"));
    }

    private void policy(Actor a, Long quota) {
        UUID plan = UUID.randomUUID(); plans.add(plan);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Worker quota fixture',10000,'VND',1,'ACTIVE')",
                plan, "WORKER_QUOTA_" + plan);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, a.farm());
            jdbc.update("DELETE FROM farm_entitlement_terms WHERE farm_id=?", a.farm());
            jdbc.update("""
                    INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,
                        policy_snapshot,policy_revision,policy_origin) VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')
                    """, UUID.randomUUID(), a.farm(), plan, Timestamp.from(Instant.now().minusSeconds(60)),
                    Timestamp.from(Instant.parse("2090-01-01T00:00:00Z")),
                    "{\"schemaVersion\":1,\"capabilities\":[],\"limits\":{\"activeCattle\":50,\"workerSeats\":" + quota + "}}");
        });
    }

    private String username() { String name = "seat_" + UUID.randomUUID().toString().replace("-", ""); usernames.add(name); return name; }
    private String path(Actor a) { return "/farms/" + a.farm() + "/workers"; }
    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor a) {
        return request.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }
    private MockHttpServletResponse create(Actor a, String name) throws Exception {
        return perform(as(post(path(a)), a), Map.of("username", name, "email", name + "@example.test", "displayName", "Worker fixture"));
    }
    private Worker createWorker(Actor a) throws Exception {
        var response = create(a, username()); assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentAsString()).doesNotContain("password", "temporaryPassword", "mustChangePassword", "token");
        return pending(UUID.fromString(json.readTree(response.getContentAsString()).at("/data/id").asString()));
    }
    private Worker pending(UUID membership) {
        return jdbc.queryForObject("""
                SELECT i.user_id,i.email_key,o.secret_payload FROM farm_worker_invitations i
                JOIN email_outbox o ON o.idempotency_key=i.email_key WHERE i.membership_id=? AND i.status='PENDING'
                """, (rs, row) -> {
                    String url = cipher.decrypt(rs.getBytes("secret_payload")).get("actionUrl");
                    return new Worker(membership, rs.getObject("user_id", UUID.class), url.substring(url.indexOf("#token=") + 7), rs.getString("email_key"));
                }, membership);
    }
    private void expire(Worker worker) { jdbc.update("UPDATE farm_worker_invitations SET token_expires_at=? WHERE membership_id=? AND status='PENDING'", Timestamp.from(Instant.now().minusSeconds(1)), worker.membership()); }
    private MockHttpServletResponse accept(String token) throws Exception { return perform(post("/auth/worker-invitations/accept"), Map.of("token", token, "password", "WorkerPrivate!123")); }
    private MockHttpServletResponse resend(Actor a, Worker worker) throws Exception { return perform(as(post(path(a) + "/" + worker.membership() + "/invitation"), a), null); }
    private MockHttpServletResponse status(Actor a, Worker worker, boolean active) throws Exception {
        long version = jdbc.queryForObject("SELECT version FROM farm_memberships WHERE id=?", Long.class, worker.membership());
        return perform(as(patch(path(a) + "/" + worker.membership() + "/status"), a), Map.of("active", active, "expectedVersion", version));
    }
    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, Object body) throws Exception {
        request.with(r -> { r.setRemoteAddr("worker-quota-" + UUID.randomUUID()); return r; });
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return mvc.perform(request).andReturn().getResponse();
    }
    private long countWorkers(Actor a) { return jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND farm_role='FIELD_WORKER'", Long.class, a.farm()); }
    private long countInvitations(Actor a) { return jdbc.queryForObject("SELECT count(*) FROM farm_worker_invitations WHERE farm_id=?", Long.class, a.farm()); }
    private long countEmails(Actor a) { return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key IN (SELECT email_key FROM farm_worker_invitations WHERE farm_id=?)", Long.class, a.farm()); }
    private boolean awaitBlocked(int locker) {
        Instant deadline = Instant.now().plusSeconds(5);
        while (Instant.now().isBefore(deadline)) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND ?=ANY(pg_blocking_pids(pid)))", Boolean.class, locker))) return true;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        }
        return false;
    }
    private <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            var a = pool.submit(() -> { gate.await(); return first.call(); });
            var b = pool.submit(() -> { gate.await(); return second.call(); });
            gate.countDown();
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }
}
