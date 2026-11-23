package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins.Carrier;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.dto.RefreshTokenRequest;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.notifications.api.PushInstallations;
import com.smartcattle.core_service.domain.notifications.delivery.NotificationRetentionService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.Map;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Callable;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fabricated account/device data only, with no email, farm or external provider required. */
@SpringBootTest(properties = {"app.notifications.push.registration-enabled=true",
        "app.notifications.push.project-id=10000000-0000-0000-0000-000000000001",
        "app.notifications.push.environment=development",
        "app.notifications.push.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationInstallationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String PROJECT = "10000000-0000-0000-0000-000000000001";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired UserRepository users;
    @Autowired AuthService authService;
    @Autowired PushInstallations pushInstallations;
    @Autowired NotificationRetentionService retention;
    private UUID user, installation;
    private String token;

    @BeforeEach void fixture() {
        user = account(); installation = UUID.randomUUID(); token = "ExpoPushToken[fixture-" + installation + "]";
    }

    @Test void emailLessAccountRegistersWithoutFarmAndCannotReadSecretOrTokenBack() throws Exception {
        var registered = register(user, 0, null);
        assertThat(registered.path("generation").asLong()).isEqualTo(1);
        assertThat(registered.path("installationSecret").asText()).matches("[A-Za-z0-9_-]{43}");
        var response = mvc.perform(as(get(path()), user)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(token, "installationSecret", "ciphertext", "fingerprint", "secretHash");
    }

    @Test void firstResponseCanBeLostAndRecoveredOnlyByTheCurrentOwner() throws Exception {
        register(user, 0, null);
        mvc.perform(as(post(path() + "/secret-rotations").contentType("application/json")
                .content("{\"expectedGeneration\":1}"), account())).andExpect(status().isNotFound());
        var response = mvc.perform(as(post(path() + "/secret-rotations").contentType("application/json")
                .content("{\"expectedGeneration\":1}"), user)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsString()).path("data").path("generation").asLong()).isEqualTo(2);
    }

    @Test void rebindRequiresExistingSecretAndFencesTheOldOwner() throws Exception {
        var first = register(user, 0, null); UUID next = account();
        mvc.perform(as(put(path()).contentType("application/json").content(body(1, "A".repeat(43))), next))
                .andExpect(status().isConflict());
        var rebound = register(next, 1, first.path("installationSecret").asText());
        assertThat(rebound.path("generation").asLong()).isEqualTo(2);
        mvc.perform(as(delete(path()).contentType("application/json").content(json.writeValueAsString(Map.of(
                "expectedGeneration", 1, "installationSecret", first.path("installationSecret").asText()))), user))
                .andExpect(status().isNotFound());
        mvc.perform(as(get(path()), next)).andExpect(status().isOk());
    }

    @Test void activeMaterialCannotBeNullEvenInDirectDatabaseWrites() throws Exception {
        register(user, 0, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_installations SET token_ciphertext=null WHERE id=?", installation))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE notification_installations SET token_fingerprint=null WHERE id=?", installation))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void twoInstallationsCannotClaimTheSameTokenAndDoNotDiscloseItsOwner() throws Exception {
        register(user, 0, null); UUID original = installation; installation = UUID.randomUUID();
        var response = mvc.perform(as(put(path()).contentType("application/json").content(body(0, null)), account()))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(token, original.toString(), user.toString());
    }

    @Test void revokedInstallationErasesDestinationMaterialAndCanBeRegisteredAgainWithItsSecret() throws Exception {
        var first = register(user, 0, null); String secret = first.path("installationSecret").asText();
        mvc.perform(as(delete(path()).contentType("application/json").content(json.writeValueAsString(Map.of(
                "expectedGeneration", 1, "installationSecret", secret))), user)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT state FROM notification_installations WHERE id=?", String.class, installation)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT token_ciphertext FROM notification_installations WHERE id=?", byte[].class, installation)).isNull();
        assertThat(register(user, 2, secret).path("generation").asLong()).isEqualTo(3);
    }

    @Test void staleUpdateAndStaleDeleteCannotUndoASecretRotation() throws Exception {
        String oldSecret = register(user, 0, null).path("installationSecret").asText();
        mvc.perform(as(post(path() + "/secret-rotations").contentType("application/json").content("{\"expectedGeneration\":1}"), user))
                .andExpect(status().isOk());
        mvc.perform(as(put(path()).contentType("application/json").content(body(1, oldSecret)), user)).andExpect(status().isConflict());
        mvc.perform(as(delete(path()).contentType("application/json").content(json.writeValueAsString(Map.of(
                "expectedGeneration", 1, "installationSecret", oldSecret))), user)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT binding_generation FROM notification_installations WHERE id=?", Long.class, installation)).isEqualTo(2);
    }

    @Test void loggingOutOneRefreshFamilyStopsItsPushAndRegistryWithoutRevokingTheOtherDevice() throws Exception {
        jdbc.update("UPDATE users SET email_verified=true WHERE id=?", user);
        var account = users.findById(user).orElseThrow();
        var firstSession = authService.createAuthResponse(account);
        var secondSession = authService.createAuthResponse(account);
        UUID firstInstallation = installation;
        mvc.perform(put(path()).header("Authorization", "Bearer " + firstSession.getToken()).contentType("application/json")
                .content(body(0, null))).andExpect(status().isOk());
        installation = UUID.randomUUID();
        token = "ExpoPushToken[other-" + installation + "]";
        UUID secondInstallation = installation;
        mvc.perform(put(path()).header("Authorization", "Bearer " + secondSession.getToken()).contentType("application/json")
                .content(body(0, null))).andExpect(status().isOk());
        var tx = new TransactionTemplate(transactions);
        var beforeLogout = tx.execute(status -> pushInstallations.candidates(user, 0, null));
        assertThat(beforeLogout).extracting(PushInstallations.Reference::id).containsExactlyInAnyOrder(firstInstallation, secondInstallation);
        var firstQueued = beforeLogout.stream().filter(ref -> ref.id().equals(firstInstallation)).findFirst().orElseThrow();
        var secondQueued = beforeLogout.stream().filter(ref -> ref.id().equals(secondInstallation)).findFirst().orElseThrow();
        mvc.perform(post("/auth/logout").contentType("application/json")
                .content(json.writeValueAsString(Map.of("refreshToken", firstSession.getRefreshToken())))).andExpect(status().isOk());
        var loggedOut = tx.execute(status -> pushInstallations.resolve(firstQueued, 0, null));
        var stillSignedIn = tx.execute(status -> pushInstallations.resolve(secondQueued, 0, null));
        var remaining = tx.execute(status -> pushInstallations.candidates(user, 0, null));
        assertThat(loggedOut).isEmpty();
        assertThat(stillSignedIn).isPresent();
        assertThat(remaining).extracting(PushInstallations.Reference::id).containsExactly(secondInstallation);
        mvc.perform(get("/notification-installations/" + firstInstallation)
                .header("Authorization", "Bearer " + firstSession.getToken())).andExpect(status().isUnauthorized());
        mvc.perform(get(path()).header("Authorization", "Bearer " + secondSession.getToken())).andExpect(status().isOk());
        retention.purgeExpired();
        assertThat(jdbc.queryForObject("SELECT token_ciphertext FROM notification_installations WHERE id=?", byte[].class, firstInstallation)).isNull();
        assertThat(jdbc.queryForObject("SELECT token_ciphertext IS NOT NULL FROM notification_installations WHERE id=?", Boolean.class, secondInstallation)).isTrue();
    }

    @Test void normalRefreshKeepsPushButReuseOfARotatedTokenRevokesOnlyItsLoginOrigin() throws Exception {
        jdbc.update("UPDATE users SET email_verified=true WHERE id=?", user);
        var session = authService.createAuthResponse(users.findById(user).orElseThrow());
        mvc.perform(put(path()).header("Authorization", "Bearer " + session.getToken()).contentType("application/json")
                .content(body(0, null))).andExpect(status().isOk());
        var rotated = authService.refreshToken(new RefreshTokenRequest(session.getRefreshToken()));
        var tx = new TransactionTemplate(transactions);
        var reference = tx.execute(status -> pushInstallations.candidates(user, 0, null)).getFirst();
        var afterRotation = tx.execute(status -> pushInstallations.resolve(reference, 0, null));
        assertThat(afterRotation).isPresent();
        mvc.perform(get(path()).header("Authorization", "Bearer " + rotated.getToken())).andExpect(status().isOk());
        assertThatThrownBy(() -> authService.refreshToken(new RefreshTokenRequest(session.getRefreshToken())))
                .isInstanceOf(AppException.class);
        var afterReuse = tx.execute(status -> pushInstallations.resolve(reference, 0, null));
        assertThat(afterReuse).isEmpty();
        mvc.perform(get(path()).header("Authorization", "Bearer " + rotated.getToken())).andExpect(status().isUnauthorized());
    }

    @Test void currentAccountStateIsRecheckedRatherThanTrustingThePrincipalSnapshot() throws Exception {
        register(user, 0, null);
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
        mvc.perform(as(get(path()), user)).andExpect(status().isUnauthorized());
        mvc.perform(as(post(path() + "/secret-rotations").contentType("application/json").content("{\"expectedGeneration\":1}"), user))
                .andExpect(status().isUnauthorized());
    }

    @Test void disabledAccountIsRejected() throws Exception {
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", user);
        mvc.perform(as(put(path()).contentType("application/json").content(body(0, null)), user)).andExpect(status().isUnauthorized());
    }

    @Test void originalLoginGenerationIsPreservedWhenANewerLoginAlreadyExists() throws Exception {
        var auth = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(user).tokenVersion(0).build(), null, List.of());
        auth.setDetails(new AuthenticationOrigin(user, 0, 1));
        mvc.perform(put(path()).with(authentication(auth)).contentType("application/json").content(body(0, null))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT authentication_generation FROM notification_installations WHERE id=?", Long.class, installation)).isEqualTo(1);
    }

    @Test void browserOrMcpCarrierIsNotAnApplicationRegistrationSession() throws Exception {
        var auth = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(user).tokenVersion(0).build(), null, List.of());
        auth.setDetails((Carrier) () -> new AuthenticationOrigin(user, 0, 3));
        mvc.perform(put(path()).with(authentication(auth)).contentType("application/json").content(body(0, null))).andExpect(status().isUnauthorized());
    }

    @Test void projectEnvironmentLocalePlatformAndTokenAreValidatedWithoutStorageSideEffects() throws Exception {
        for (var change : Map.of("projectId", UUID.randomUUID().toString(), "environment", "production", "locale", "fr",
                "platform", "WEB", "pushToken", "not-a-token").entrySet()) {
            var input = json.readTree(body(0, null)); ((ObjectNode) input).put(change.getKey(), change.getValue());
            mvc.perform(as(put(path()).contentType("application/json").content(input.toString()), user)).andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_installations WHERE id=?", Integer.class, installation)).isZero();
    }

    @Test void unauthenticatedAndOtherAccountMetadataAccessIsDenied() throws Exception {
        register(user, 0, null);
        mvc.perform(get(path())).andExpect(status().isUnauthorized());
        mvc.perform(as(get(path()), account())).andExpect(status().isNotFound());
    }

    @Test void tokenVersionIsRecheckedAfterWaitingForTheActualAccountLock() throws Exception {
        AtomicReference<Future<Integer>> pending = new AtomicReference<>();
        String payload = body(0, null);
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, user);
                jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
                pending.set(executor.submit(() -> mvc.perform(as(put(path()).contentType("application/json").content(payload), user))
                        .andReturn().getResponse().getStatus()));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("registration must wait for the real credential-mutation lock").isTrue();
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_installations WHERE id=?", Integer.class, installation)).isZero();
    }

    @Test void logoutCommittedDuringAccountLockWaitStopsRegistryAccessWithoutChangingTokenVersion() throws Exception {
        jdbc.update("UPDATE users SET email_verified=true WHERE id=?", user);
        var session = authService.createAuthResponse(users.findById(user).orElseThrow());
        AtomicReference<Future<Integer>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, user);
                authService.logout(session.getRefreshToken());
                pending.set(executor.submit(() -> mvc.perform(get(path()).header("Authorization", "Bearer " + session.getToken()))
                        .andReturn().getResponse().getStatus()));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("registry must wait for logout's account lock").isTrue();
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, user)).isZero();
    }

    @Test void concurrentSecretRotationsHaveExactlyOneWinnerAndOneAuditOccurrence() throws Exception {
        register(user, 0, null);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var attempt = (Callable<Integer>) () -> {
                start.await();
                return mvc.perform(as(post(path() + "/secret-rotations").contentType("application/json")
                        .content("{\"expectedGeneration\":1}"), user)).andReturn().getResponse().getStatus();
            };
            var a = executor.submit(attempt); var b = executor.submit(attempt); start.countDown();
            assertThat(List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_installation_audit WHERE installation_id=?", Integer.class, installation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT binding_generation FROM notification_installations WHERE id=?", Long.class, installation)).isEqualTo(2);
    }

    private UUID account() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,enabled,email,email_verified,authentication_generation) VALUES (?,?,'fixture-only',true,null,false,3)", id, "push_" + id);
        return id;
    }
    private JsonNode register(UUID actor, long generation, String secret) throws Exception {
        var response = mvc.perform(as(put(path()).contentType("application/json").content(body(generation, secret)), actor))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("data");
    }
    private String path() { return "/notification-installations/" + installation; }
    private String body(long generation, String secret) throws Exception {
        var body = new HashMap<String, Object>();
        body.put("projectId", PROJECT); body.put("environment", "development"); body.put("platform", "ANDROID");
        body.put("locale", "vi"); body.put("pushToken", token); body.put("expectedGeneration", generation);
        if (secret != null) body.put("installationSecret", secret);
        return json.writeValueAsString(body);
    }
    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, UUID actor) {
        var auth = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(actor).tokenVersion(0).build(), null, List.of());
        auth.setDetails(new AuthenticationOrigin(actor, 0, 3));
        return request.with(authentication(auth)).with(r -> {
            int suffix = actor.hashCode() & 65535;
            r.setRemoteAddr("198.18." + (suffix >>> 8) + "." + (suffix & 255)); return r;
        });
    }
}
