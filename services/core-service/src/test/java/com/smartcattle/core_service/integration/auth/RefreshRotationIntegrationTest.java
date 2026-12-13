package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.dto.RefreshTokenRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.account-onboarding.enabled=true",
        "app.activity.enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RefreshRotationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired OnboardingService onboarding;
    @Autowired FarmEmailVerificationService verification;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired AuthService auth;
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean JwtService jwt;

    @Test void simultaneousRefreshRequestsCannotBothRotateOneToken() throws Exception {
        String name = "race_" + UUID.randomUUID().toString().replace("-", "");
        var session = registerVerified(new OnboardingRequest(name, name + "@example.test", "StrongPass!123", name, "Race farm", null));
        UUID userId = session.getUser().getId();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
            Callable<Boolean> refresh = () -> {
                ready.countDown(); start.await();
                var request = new RefreshTokenRequest(); request.setRefreshToken(session.getRefreshToken());
                try { auth.refreshToken(request); return true; }
                catch (AppException ex) { assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID); return false; }
            };
            var a = executor.submit(refresh); var b = executor.submit(refresh);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked=false", Integer.class, userId))
                    .isZero();
        } finally {
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void storedRefreshValuesAreNotBearerCredentials() {
        String name = "digest_" + UUID.randomUUID().toString().replace("-", "");
        var first = registerVerified(new OnboardingRequest(name, name + "@example.test",
                "StrongPass!123", name, "Digest farm", null));
        UUID userId = first.getUser().getId();
        try {
            String stored = jdbc.queryForObject("select token from refresh_tokens where user_id=?", String.class, userId);
            assertThat(stored.equals(first.getRefreshToken())).isFalse();
            assertThatThrownBy(() -> auth.refreshSession(stored)).isInstanceOfSatisfying(AppException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));
            var rotated = auth.refreshSession(first.getRefreshToken());
            assertThat(rotated.response().getRefreshToken().equals(first.getRefreshToken())).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and token !~ '^[0-9a-f]{64}$'",
                    Integer.class, userId)).isZero();
        } finally {
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void expiredRefreshCannotIssueAnotherToken() {
        String name = "expired_" + UUID.randomUUID().toString().replace("-", "");
        var session = registerVerified(new OnboardingRequest(name, name + "@example.test",
                "StrongPass!123", name, "Expired farm", null));
        UUID userId = session.getUser().getId();
        try {
            jdbc.update("update refresh_tokens set expiry_date=current_timestamp where user_id=?", userId);
            assertThatThrownBy(() -> auth.refreshSession(session.getRefreshToken())).isInstanceOfSatisfying(
                    AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_EXPIRED));
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=?", Integer.class, userId))
                    .isZero();
        } finally {
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void replayRevokesOnlyTheRotatedRefreshFamily() throws Exception {
        String name = "replay_" + UUID.randomUUID().toString().replace("-", "");
        var firstSession = registerVerified(new OnboardingRequest(name, name + "@example.test",
                "StrongPass!123", name, "Replay farm", null));
        UUID userId = firstSession.getUser().getId();
        try {
            var secondSession = auth.createAuthResponse(users.findById(userId).orElseThrow());
            var firstRotation = new RefreshTokenRequest();
            firstRotation.setRefreshToken(firstSession.getRefreshToken());
            var rotatedSession = auth.refreshToken(firstRotation);

            UUID firstFamily = jdbc.queryForObject(
                    "select family_id from refresh_tokens where token=?", UUID.class, StoredRefresh.digest(firstSession.getRefreshToken()));
            UUID successorFamily = jdbc.queryForObject(
                    "select family_id from refresh_tokens where token=?", UUID.class, StoredRefresh.digest(rotatedSession.getRefreshToken()));
            assertThat(successorFamily).isEqualTo(firstFamily);
            assertAccess(rotatedSession, 200);

            auth.purgeExpiredRefreshTokens();

            assertThatThrownBy(() -> auth.refreshToken(firstRotation))
                    .isInstanceOfSatisfying(AppException.class, exception ->
                            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));

            var replayedSuccessor = new RefreshTokenRequest();
            assertAccess(firstSession, 401);
            assertAccess(rotatedSession, 401);
            assertAccess(secondSession, 200);
            replayedSuccessor.setRefreshToken(rotatedSession.getRefreshToken());
            assertThatThrownBy(() -> auth.refreshToken(replayedSuccessor))
                    .isInstanceOfSatisfying(AppException.class, exception ->
                            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));

            var independentFamily = new RefreshTokenRequest();
            independentFamily.setRefreshToken(secondSession.getRefreshToken());
            assertThat(auth.refreshToken(independentFamily).getRefreshToken()).isNotBlank();
            UUID secondFamily = jdbc.queryForObject(
                    "select family_id from refresh_tokens where token=?", UUID.class, StoredRefresh.digest(secondSession.getRefreshToken()));
            assertThat(secondFamily).isNotEqualTo(firstFamily);
        } finally {
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void refreshRacingLogoutAllCannotLeaveUsableRefreshSession() throws Exception {
        String name = "race_logout_" + UUID.randomUUID().toString().replace("-", "");
        var session = registerVerified(new OnboardingRequest(name, name + "@example.test", "StrongPass!123", name, "Race farm", null));
        UUID userId = session.getUser().getId();
        User user = users.findById(userId).orElseThrow();
        var refreshEnteredTokenGeneration = new CountDownLatch(1);
        var allowRefreshToCommit = new CountDownLatch(1);
        var refreshBackendPid = new AtomicInteger();
        doAnswer(invocation -> {
            refreshBackendPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
            refreshEnteredTokenGeneration.countDown();
            assertThat(allowRefreshToCommit.await(10, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(jwt).generateToken(any(User.class), anyLong());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var refreshRequest = new RefreshTokenRequest();
            refreshRequest.setRefreshToken(session.getRefreshToken());
            Future<AuthResponse> refresh = executor.submit(
                    () -> auth.refreshToken(refreshRequest));
            assertThat(refreshEnteredTokenGeneration.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> logoutAll = executor.submit(() -> auth.logoutAll(user));
            awaitLockWaiterBlockedBy(refreshBackendPid.get());

            allowRefreshToCommit.countDown();
            var rotated = refresh.get(10, TimeUnit.SECONDS);
            logoutAll.get(10, TimeUnit.SECONDS);
            assertAccess(rotated, 401);

            var rotatedRequest = new RefreshTokenRequest();
            rotatedRequest.setRefreshToken(rotated.getRefreshToken());
            assertThatThrownBy(() -> auth.refreshToken(rotatedRequest))
                    .isInstanceOfSatisfying(AppException.class, exception ->
                            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=?", Integer.class, userId))
                    .isZero();
        } finally {
            allowRefreshToCommit.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void logoutDuringRefreshRotationRevokesItsSuccessorButPreservesOtherSessionFamilies() throws Exception {
        String name = "race_session_" + UUID.randomUUID().toString().replace("-", "");
        var session = registerVerified(new OnboardingRequest(name, name + "@example.test",
                "StrongPass!123", name, "Race farm", null));
        UUID userId = session.getUser().getId();
        User user = users.findById(userId).orElseThrow();
        var independentSession = auth.createAuthResponse(user);

        var refreshEnteredTokenGeneration = new CountDownLatch(1);
        var allowRefreshToCommit = new CountDownLatch(1);
        var refreshBackendPid = new AtomicInteger();
        doAnswer(invocation -> {
            refreshBackendPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
            refreshEnteredTokenGeneration.countDown();
            assertThat(allowRefreshToCommit.await(10, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(jwt).generateToken(any(User.class), anyLong());

        var executor = Executors.newFixedThreadPool(2);
        try {
            var refreshRequest = new RefreshTokenRequest();
            refreshRequest.setRefreshToken(session.getRefreshToken());
            Future<AuthResponse> refresh = executor.submit(() -> auth.refreshToken(refreshRequest));
            assertThat(refreshEnteredTokenGeneration.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> logout = executor.submit(() -> auth.logout(session.getRefreshToken()));
            awaitLockWaiterBlockedBy(refreshBackendPid.get());

            allowRefreshToCommit.countDown();
            var rotated = refresh.get(10, TimeUnit.SECONDS);
            logout.get(10, TimeUnit.SECONDS);
            assertAccess(session, 401);
            assertAccess(rotated, 401);
            assertAccess(independentSession, 200);

            var rotatedRequest = new RefreshTokenRequest();
            rotatedRequest.setRefreshToken(rotated.getRefreshToken());
            assertThatThrownBy(() -> auth.refreshToken(rotatedRequest))
                    .isInstanceOfSatisfying(AppException.class, exception ->
                            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));

            var independentRequest = new RefreshTokenRequest();
            independentRequest.setRefreshToken(independentSession.getRefreshToken());
            assertThat(auth.refreshToken(independentRequest).getRefreshToken()).isNotBlank();
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked=false",
                    Integer.class, userId)).isEqualTo(1);
        } finally {
            allowRefreshToCommit.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            clearSessionSideEffects(userId, name);
        }
    }

    @Test void rotatedRefreshTokenPreservesNonPersistentFlag() {
        String name = "persist_" + UUID.randomUUID().toString().replace("-", "");
        var first = registerVerified(new OnboardingRequest(name, name + "@example.test",
                "StrongPass!123", name, "Persist farm", null));
        UUID userId = first.getUser().getId();
        try {
            var sessionOnly = auth.createAuthResponse(users.findById(userId).orElseThrow(), false);
            Boolean storedBefore = jdbc.queryForObject(
                    "select persistent from refresh_tokens where token=?", Boolean.class, StoredRefresh.digest(sessionOnly.getRefreshToken()));
            assertThat(storedBefore).isFalse();

            var rotated = auth.refreshSession(sessionOnly.getRefreshToken());
            assertThat(rotated.persistent()).isFalse();
            Boolean storedAfter = jdbc.queryForObject(
                    "select persistent from refresh_tokens where token=?", Boolean.class, StoredRefresh.digest(rotated.response().getRefreshToken()));
            assertThat(storedAfter).isFalse();
        } finally {
            clearSessionSideEffects(userId, name);
        }
    }

    private void assertAccess(AuthResponse session, int expected) throws Exception {
        int status = mvc.perform(get("/auth/me").header("Authorization", "Bearer " + session.getToken()))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(expected);
    }

    private void clearSessionSideEffects(UUID user, String name) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("delete from refresh_tokens where user_id=?", user);
            jdbc.update("delete from email_outbox where idempotency_key like ?", "farm-verify:" + name + ":%");
        });
    }

    private AuthResponse registerVerified(OnboardingRequest request) {
        onboarding.register(request);
        byte[] encrypted = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o
                JOIN farm_registration_drafts d ON d.email_key=o.idempotency_key
                WHERE d.email=?
                """, byte[].class, request.email());
        String link = cipher.decrypt(encrypted).get("actionUrl");
        return verification.confirm(link.substring(link.indexOf("#token=") + 7), request.password(), true, true);
    }

    private void awaitLockWaiterBlockedBy(int blockingPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean waiting = false;
        while (!waiting && System.nanoTime() < deadline) {
            waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    select exists (
                        select 1 from pg_stat_activity
                        where datname=current_database()
                          and wait_event_type='Lock'
                          and ?=any(pg_blocking_pids(pid))
                    )
                    """, Boolean.class, blockingPid));
            if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
        }
        assertThat(waiting).as("the competing auth operation must wait on the refresh transaction before continuing")
                .isTrue();
    }
}
