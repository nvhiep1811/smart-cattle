package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.ChangePasswordRequest;
import com.smartcattle.core_service.domain.auth.dto.ForgotPasswordRequest;
import com.smartcattle.core_service.domain.auth.dto.ResetPasswordRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthEmailNotices;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordResetDelivery;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.exc.StreamConstraintsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real PostgreSQL/Redis boundaries; delivery is mocked so no real email is sent. */
@SpringBootTest
@AutoConfigureMockMvc
class BackendSecurityRegressionIntegrationTest {
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired PasswordService passwords;
    @Autowired StringRedisTemplate redis;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @MockitoBean PasswordResetDelivery delivery;
    @MockitoBean AuthEmailNotices notices;
    private User user;
    private final List<String> issued = new ArrayList<>();

    @BeforeEach void setup() {
        String name = "reset_boundary_" + UUID.randomUUID();
        user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password(passwords.encode("OldPassword!123")).enabled(true).build());
        when(delivery.available()).thenReturn(true);
        when(delivery.send(anyString(), anyString(), any())).thenAnswer(call -> {
            issued.add(call.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
    }

    @AfterEach void cleanup() {
        issued.forEach(token -> redis.delete(resetKey(token)));
        if (user != null) users.deleteById(user.getId());
    }

    @Test void siblingResetLinkCannotOverwritePasswordAfterSuccessfulReset() {
        String older = issue();
        String newer = issue();
        reset(newer, "NewPassword!123");
        assertInvalid(older);
        assertThat(passwords.matches("NewPassword!123", users.findById(user.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test void resetLinkIssuedBeforePasswordChangeCannotOverwriteNewPassword() {
        String token = issue();
        var change = new ChangePasswordRequest();
        change.setOldPassword("OldPassword!123");
        change.setNewPassword("ChangedPassword!123");
        auth.changePassword(user, change);
        assertInvalid(token);
        assertThat(passwords.matches("ChangedPassword!123", users.findById(user.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test void newlyIssuedLinkWorksAfterCredentialChangeAndRemainsSingleUse() {
        reset(issue(), "NewPassword!123");
        String fresh = issue();
        reset(fresh, "NewestPassword!123");
        assertInvalid(fresh);
        assertThat(passwords.matches("NewestPassword!123", users.findById(user.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test void logoutAllDoesNotRebindOrInvalidatePasswordResetCapability() {
        String token = issue();
        auth.logoutAll(user);
        reset(token, "ResetAfterLogout!123");
        assertThat(passwords.matches("ResetAfterLogout!123", users.findById(user.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test void issuanceWaitingForPasswordChangeUsesFreshCommittedCredential() throws Exception {
        AtomicReference<Future<String>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, user.getId());
                jdbc.update("UPDATE users SET password=? WHERE id=?", passwords.encode("ChangedDuringIssuance!123"), user.getId());
                pending.set(executor.submit(this::issue));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                            Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("issuance must wait for the credential mutation's actual user lock").isTrue();
            });
            reset(pending.get().get(15, TimeUnit.SECONDS), "ResetAfterWaiting!123");
        }
        assertThat(passwords.matches("ResetAfterWaiting!123", users.findById(user.getId()).orElseThrow().getPassword())).isTrue();
    }

    @Test void legacyUuidOnlyResetLinkFailsClosed() {
        String legacy = "legacy-" + UUID.randomUUID();
        issued.add(legacy);
        redis.opsForValue().set(resetKey(legacy), user.getId().toString());
        assertInvalid(legacy);
    }

    private static String resetKey(String token) {
        try {
            return "auth:reset_token:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    @Test void mvcMapperBoundsNumericStringsAndPreservesLegacyShortNumbersAndTextFields() {
        String body = """
                {"code":"001","breed":"Test","sex":"FEMALE","source":"test","entryDate":"2026-01-01",
                 "purchasePrice":10000.50,"initialWeightKg":120.125,"initialHealthStatus":"GOOD","note":"123.45"}
                """;
        CreateCattleRequest valid = json.readValue(body, CreateCattleRequest.class);
        assertThat(valid.purchasePrice()).isEqualByComparingTo(new BigDecimal("10000.50"));
        assertThat(valid.note()).isEqualTo("123.45");
        assertThat(json.readValue(body.replace("10000.50", "\"10000.50\""), CreateCattleRequest.class).purchasePrice())
                .isEqualByComparingTo("10000.50");
        assertThat(json.readValue(body.replace("10000.50", "\"1e4\""), CreateCattleRequest.class).purchasePrice())
                .isEqualByComparingTo("10000");
        assertThat(json.readValue(body.replace("10000.50", "\"\""), CreateCattleRequest.class).purchasePrice()).isNull();
        for (String suffix : List.of("x", ".", "e+")) {
            String quoted = "\"" + "1".repeat(20_000) + suffix + "\"";
            assertThatThrownBy(() -> json.readValue(body.replace("10000.50", quoted), CreateCattleRequest.class))
                    .isInstanceOf(StreamConstraintsException.class);
        }
    }

    @Test void actualMvcRejectsLongNumericStringBeforeTenantServiceOrMutation() throws Exception {
        String price = "1".repeat(20_000) + ".";
        mvc.perform(post("/cattle").header("Authorization", "Bearer " + jwt.generateToken(user))
                        .header("X-Farm-Id", UUID.randomUUID()).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content("""
                                {"code":"probe","breed":"Test","sex":"FEMALE","source":"test","entryDate":"2026-01-01",
                                 "purchasePrice":"%s","initialWeightKg":120.125,"initialHealthStatus":"GOOD"}
                                """.formatted(price)))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_intake_records WHERE created_by=?", Integer.class, user.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE user_id=?", Integer.class, user.getId())).isZero();
    }

    private String issue() {
        var request = new ForgotPasswordRequest();
        request.setEmailOrUsername(user.getUsername());
        auth.forgotPassword(request);
        return issued.getLast();
    }

    private void reset(String token, String password) {
        var request = new ResetPasswordRequest();
        request.setResetToken(token);
        request.setNewPassword(password);
        auth.resetPassword(request);
    }

    private void assertInvalid(String token) {
        assertThatThrownBy(() -> reset(token, "AttackerPassword!123"))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_RESET_TOKEN));
    }
}
