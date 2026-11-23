package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.dto.ChangePasswordRequest;
import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.dto.RefreshTokenRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.time.LocalDate;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Actual password login, refresh rotation and farm HTTP authorization; no live delivery/provider. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MembershipSessionIsolationIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String PASSWORD = "FixturePrivatePass123!";
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired AuthService auth;
    @Autowired AuthWorkerAccounts accounts;
    @Autowired PasswordService passwords;
    @Autowired FarmCommandGuard guard;
    @Autowired TenantAccessPolicy tenantAccess;
    @Autowired TenantContext selected;
    @Autowired PlatformTransactionManager transactions;

    @Test void roleAndSelectedContextAreFreshAfterWaitingForFarmLock() throws Exception {
        Actor a = owner();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = new TransactionTemplate(transactions).execute(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, a.farm());
                var future = executor.submit(() -> {
                    var request = new ServletRequestAttributes(new MockHttpServletRequest());
                    RequestContextHolder.setRequestAttributes(request);
                    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            users.findById(a.user()).orElseThrow(), null, List.of()));
                    try {
                        return new TransactionTemplate(transactions).execute(own -> {
                            guard.lock(a.farm(), false);
                            return List.of(selected.getRole().name(), tenantAccess.require(a.farm(), false).getFarmRole().name());
                        });
                    } finally {
                        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
                    }
                });
                await().atMost(Duration.ofSeconds(10)).until(() -> {
                    return Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                            """, Boolean.class, blocker));
                });
                jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER',version=version+1 WHERE id=?", a.membership());
                return future;
            });
            assertThat(pending.get(15, TimeUnit.SECONDS)).containsExactly("FIELD_WORKER", "FIELD_WORKER");
        }
    }

    @Test void ownerProfileEditCannotReplaceTheGlobalDisplayName() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        Actor elsewhere = actor(worker.user(), b.farm(), "FIELD_WORKER");
        var accountBefore = accountRow(worker.user());
        var otherBefore = memberRow(elsewhere.membership());
        profile(a, worker.membership(), "{\"farmDisplayName\":\"Local name\",\"expectedVersion\":0,"
                + "\"displayName\":\"Not the account owner's choice\",\"phone\":\"0987654321\"}", 400);
        profile(a, worker.membership(), "{\"farmDisplayName\":\"Local name\",\"expectedVersion\":0,"
                + "\"phone\":\"0987654321\",\"employmentType\":\"SEASONAL\"}", 200);
        assertThat(accountRow(worker.user())).isEqualTo(accountBefore);
        assertThat(memberRow(elsewhere.membership())).isEqualTo(otherBefore);
    }

    @Test void signoutFarmADoesNotRevokeFarmBOrGlobalTokenVersion() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse session = login(worker.user());
        long version = ((Number) accountRow(worker.user()).get("token_version")).longValue();
        signOut(a, worker.membership());
        assertThat(accountRow(worker.user()).get("token_version")).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=? AND revoked=false", Integer.class, worker.user()))
                .isEqualTo(1);
        read(b.farm(), bearer(session), 200);
        read(a.farm(), bearer(session), 403);
    }

    @Test void refreshKeepsItsOldOriginAndCannotReenterTheSignedOutFarm() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse original = login(worker.user());
        signOut(a, worker.membership());
        AuthResponse rotated = refresh(original);
        read(b.farm(), bearer(rotated), 200);
        read(a.farm(), bearer(rotated), 403);
    }

    @Test void farmSignoutRevokesOnlyItsDeviceAndRequiresANewBindingAfterFreshLogin() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        Actor elsewhere = actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse original = login(worker.user());
        UUID installation = UUID.randomUUID();
        registerDevice(a.farm(), bearer(original), installation, 200);
        registerDevice(b.farm(), bearer(original), installation, 200);
        var otherMemberBefore = memberRow(elsewhere.membership());
        var otherDeviceBefore = jdbc.queryForMap("SELECT * FROM sync_devices WHERE farm_membership_id=?",
                elsewhere.membership());

        signOut(a, worker.membership());

        assertThat(jdbc.queryForObject("SELECT status FROM sync_devices WHERE farm_membership_id=?",
                String.class, worker.membership())).isEqualTo("REVOKED");
        assertThat(memberRow(elsewhere.membership())).isEqualTo(otherMemberBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM sync_devices WHERE farm_membership_id=?",
                elsewhere.membership())).isEqualTo(otherDeviceBefore);
        registerDevice(a.farm(), bearer(original), UUID.randomUUID(), 403);
        registerDevice(b.farm(), bearer(original), installation, 200);

        AuthResponse fresh = login(worker.user());
        registerDevice(a.farm(), bearer(fresh), installation, 409);
        registerDevice(a.farm(), bearer(fresh), UUID.randomUUID(), 200);
    }

    @Test void signedOutWorkerCannotReadCanonicalEntitlementsOfThatFarm() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse session = login(worker.user());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", a.farm()).header("Authorization", bearer(session)))
                .andExpect(status().isOk());
        signOut(a, worker.membership());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", a.farm()).header("Authorization", bearer(session)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", b.farm()).header("Authorization", bearer(session)))
                .andExpect(status().isOk());
    }

    @Test @Transactional
    void readOnlyEntitlementSummaryAlsoRejectsTheRevokedMembershipOrigin() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse session = login(worker.user());
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP
                WHERE singleton AND phase='LEGACY'
                """, "b".repeat(64));
        var before = mvc.perform(get("/farms/{farm}/subscription/entitlements", a.farm())
                        .header("Authorization", bearer(session))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(before).at("/data/accessState").asString()).isEqualTo("READ_ONLY");
        signOut(a, worker.membership());
        assertThat(jdbc.queryForObject("SELECT required_after_authentication_generation FROM farm_memberships WHERE id=?",
                Long.class, worker.membership())).isEqualTo(jdbc.queryForObject(
                        "SELECT authentication_generation FROM users WHERE id=?", Long.class, worker.user()));
        mvc.perform(get("/farms/{farm}/subscription/entitlements", a.farm()).header("Authorization", bearer(session)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", b.farm()).header("Authorization", bearer(session)))
                .andExpect(status().isOk());
    }

    @Test void freshLoginElsewhereDoesNotUpgradeAnOlderBearerOrRefreshFamily() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse original = login(worker.user());
        signOut(a, worker.membership());
        AuthResponse fresh = login(worker.user());
        read(a.farm(), bearer(fresh), 200);
        read(a.farm(), bearer(original), 403);
        AuthResponse oldFamilyRotation = refresh(original);
        read(a.farm(), bearer(oldFamilyRotation), 403);
        read(b.farm(), bearer(oldFamilyRotation), 200);
    }

    @Test void legacyBearerIsDeniedOnlyOnTheMembershipWithACutoff() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        read(a.farm(), worker.bearer(), 200);
        signOut(a, worker.membership());
        read(b.farm(), worker.bearer(), 200);
        mvc.perform(get("/barns").header("Authorization", worker.bearer()).header("X-Farm-Id", a.farm())
                        .header("X-Authentication-Origin-Generation", Long.MAX_VALUE))
                .andExpect(status().isForbidden());
    }

    @Test void offboardingTheLastMembershipDoesNotDisableOrGloballySignOutTheAccount() throws Exception {
        Actor a = owner(), worker = worker(a);
        AuthResponse original = login(worker.user());
        long version = ((Number) accountRow(worker.user()).get("token_version")).longValue();
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        assertThat(accountRow(worker.user()).get("token_version")).isEqualTo(version);
        assertThat(accountRow(worker.user()).get("enabled")).isEqualTo(true);
        mvc.perform(get("/auth/me").header("Authorization", bearer(original))).andExpect(status().isOk());
        AuthResponse rotated = refresh(original);
        assertThat(rotated.getUser().getMemberships()).singleElement()
                .satisfies(member -> assertThat(member.status()).isEqualTo("DISABLED"));
        read(a.farm(), bearer(rotated), 403);
    }

    @Test void temporaryDisableAndEnableDoesNotResurrectOldFarmCredentials() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse original = login(worker.user());
        setStatus(a, worker.membership(), false, 0);
        setStatus(a, worker.membership(), true, 1);
        read(a.farm(), bearer(original), 403);
        read(b.farm(), bearer(original), 200);
        read(a.farm(), bearer(login(worker.user())), 200);
    }

    @Test void selfLogoutAllStillRevokesEveryFarm() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        actor(worker.user(), b.farm(), "FIELD_WORKER");
        AuthResponse session = login(worker.user());
        auth.logoutAll(users.findById(worker.user()).orElseThrow());
        read(a.farm(), bearer(session), 401);
        read(b.farm(), bearer(session), 401);
    }

    @ParameterizedTest @ValueSource(strings = {"LOGOUT_ALL", "CHANGE_PASSWORD"})
    void globalCredentialChangesRefreshAnAccountCachedBeforeAnotherDeviceLogin(String operation) throws Exception {
        Actor a = owner();
        login(a.user());
        try (var executor = Executors.newSingleThreadExecutor()) {
            assertThatCode(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                var cached = users.findById(a.user()).orElseThrow();
                long previous = cached.getAuthenticationGeneration();
                try {
                    executor.submit(() -> login(a.user())).get(15, TimeUnit.SECONDS);
                } catch (Exception failedLogin) { throw new IllegalStateException(failedLogin); }
                assertThat(cached.getAuthenticationGeneration()).isEqualTo(previous);
                assertThat(jdbc.queryForObject("SELECT authentication_generation FROM users WHERE id=?", Long.class, a.user()))
                        .isEqualTo(previous + 1);
                if (operation.equals("LOGOUT_ALL")) auth.logoutAll(cached);
                else {
                    var change = new ChangePasswordRequest(); change.setOldPassword(PASSWORD);
                    change.setNewPassword("ChangedPrivatePass123!"); auth.changePassword(cached, change);
                }
            })).doesNotThrowAnyException();
        }
        assertThat(accountRow(a.user()).get("token_version")).isEqualTo(1L);
        assertThat(accountRow(a.user()).get("authentication_generation")).isEqualTo(2L);
        if (operation.equals("CHANGE_PASSWORD")) assertThat(passwords.matches("ChangedPrivatePass123!",
                users.findById(a.user()).orElseThrow().getPassword())).isTrue();
    }

    @Test void invitationParticipantLockRefreshesAnAccountCachedBeforeAnotherDeviceLogin() throws Exception {
        Actor a = owner();
        login(a.user());
        try (var executor = Executors.newSingleThreadExecutor()) {
            assertThatCode(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                var cached = users.findById(a.user()).orElseThrow();
                long previous = cached.getAuthenticationGeneration();
                try {
                    executor.submit(() -> login(a.user())).get(15, TimeUnit.SECONDS);
                } catch (Exception failedLogin) { throw new IllegalStateException(failedLogin); }
                assertThat(cached.getAuthenticationGeneration()).isEqualTo(previous);
                var locked = accounts.lockParticipants(List.of(a.user())).get(a.user());
                assertThat(locked.getAuthenticationGeneration()).isEqualTo(previous + 1);
            })).doesNotThrowAnyException();
        }
        assertThat(accountRow(a.user()).get("token_version")).isEqualTo(0L);
        assertThat(accountRow(a.user()).get("authentication_generation")).isEqualTo(2L);
    }

    private AuthResponse login(UUID user) {
        var account = users.findById(user).orElseThrow();
        if (!passwords.matches(PASSWORD, account.getPassword())) {
            account.setPassword(passwords.encode(PASSWORD));
            users.saveAndFlush(account);
        }
        var request = new PasswordLoginRequest();
        request.setUsernameOrEmail(account.getUsername());
        request.setPassword(PASSWORD);
        var response = auth.passwordLogin(request);
        users.flush(); // Rollback-only fixtures must expose the issued origin to subsequent JDBC checks.
        return response;
    }

    private AuthResponse refresh(AuthResponse session) {
        var request = new RefreshTokenRequest(); request.setRefreshToken(session.getRefreshToken());
        return auth.refreshToken(request);
    }

    private String bearer(AuthResponse session) { return "Bearer " + session.getToken(); }

    private void registerDevice(UUID farm, String bearer, UUID installation, int expected) throws Exception {
        mvc.perform(post("/sync/devices").header("Authorization", bearer).header("X-Farm-Id", farm)
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "installationId", installation, "platform", "ANDROID", "appVersion", "fixture"))))
                .andExpect(status().is(expected));
    }

    private void signOut(Actor owner, UUID worker) throws Exception {
        mvc.perform(post("/farms/{farm}/workers/{member}/sign-out", owner.farm(), worker)
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk());
    }

    private void read(UUID farm, String bearer, int expected) throws Exception {
        mvc.perform(get("/barns").header("Authorization", bearer).header("X-Farm-Id", farm))
                .andExpect(status().is(expected));
    }

    private void setStatus(Actor owner, UUID worker, boolean active, long version) throws Exception {
        mvc.perform(patch("/farms/{farm}/workers/{member}/status", owner.farm(), worker)
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "active", active, "expectedVersion", version))))
                .andExpect(status().isOk());
    }
}
