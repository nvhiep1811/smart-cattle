package com.smartcattle.core_service.domain.farm;

import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.domain.farm.service.FarmRegistrationDraftCleanupService;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class FarmEmailVerificationIntegrationTest {
    @Autowired OnboardingService onboarding;
    @Autowired FarmEmailVerificationService verification;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired JdbcTemplate jdbc;
    @Autowired FarmRegistrationDraftCleanupService cleanupService;

    @Test
    void signupCreatesOnlyDraftUntilOneTimeVerification() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "owner_" + suffix;
        String email = "owner_" + suffix + "@example.test";
        OnboardingRequest request = new OnboardingRequest(username, email, "StrongPassword123!",
                "Owner", "Farm " + suffix, "Hanoi", null, "VN");
        try {
            onboarding.register(request);
            assertThat(count("users", "email", email)).isZero();
            assertThat(count("farms", "name", "Farm " + suffix)).isZero();
            String token = currentToken(email);
            assertThat(verification.confirm(token).getToken()).isNotBlank();
            assertThat(count("users", "email", email)).isEqualTo(1);
            assertThat(count("farms", "name", "Farm " + suffix)).isEqualTo(1);
            assertThatThrownBy(() -> verification.confirm(token)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key LIKE ?",
                    byte[].class, "farm-verify:" + username + ":%")) .isNull();
        } finally {
            cleanup(username, email, "Farm " + suffix);
        }
    }

    @Test
    void resendRotatesTokenAndCancelsOldEncryptedMail() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "resend_" + suffix;
        String email = "resend_" + suffix + "@example.test";
        String farmName = "Farm " + suffix;
        try {
            onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!",
                    "Owner", farmName, null));
            String oldToken = currentToken(email);
            String oldKey = jdbc.queryForObject("SELECT email_key FROM farm_registration_drafts WHERE email=?",
                    String.class, email);
            verification.resend(email);
            assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?",
                    String.class, oldKey)).isEqualTo("CANCELED");
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                    byte[].class, oldKey)).isNull();
            assertThatThrownBy(() -> verification.confirm(oldToken)).isInstanceOf(RuntimeException.class);
            assertThat(verification.confirm(currentToken(email)).getToken()).isNotBlank();
        } finally {
            cleanup(username, email, farmName);
        }
    }

    @Test
    void expiredDraftCannotVerifyAndCleanupReleasesIdentifiers() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "expired_" + suffix;
        String email = username + "@example.test";
        String farmName = "Farm " + suffix;
        OnboardingRequest request = new OnboardingRequest(username, email, "StrongPassword123!",
                "Owner", farmName, null);
        try {
            onboarding.register(request);
            String token = currentToken(email);
            jdbc.update("UPDATE farm_registration_drafts SET token_expires_at=now()-interval '1 second' WHERE email=?",
                    email);
            assertThatThrownBy(() -> verification.confirm(token)).isInstanceOf(RuntimeException.class);
            jdbc.update("UPDATE farm_registration_drafts SET expires_at=now()-interval '1 second' WHERE email=?",
                    email);
            cleanupService.cleanup();
            assertThat(count("farm_registration_drafts", "email", email)).isZero();
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key LIKE ?",
                    byte[].class, "farm-verify:" + username + ":%")).isNull();
            onboarding.register(request);
            assertThat(count("farm_registration_drafts", "email", email)).isEqualTo(1);
        } finally {
            cleanup(username, email, farmName);
        }
    }

    @Test
    void concurrentConfirmationCreatesOnlyOneAccountAndFarm() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "concur_" + suffix;
        String email = username + "@example.test";
        String farmName = "Farm " + suffix;
        try {
            onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!",
                    "Owner", farmName, null));
            String token = currentToken(email);
            try (var pool = Executors.newFixedThreadPool(2)) {
                CountDownLatch start = new CountDownLatch(1);
                var first = pool.submit(() -> { start.await(); return confirmSucceeded(token); });
                var second = pool.submit(() -> { start.await(); return confirmSucceeded(token); });
                start.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS)).isTrue();
            }
            assertThat(count("users", "email", email)).isEqualTo(1);
            assertThat(count("farms", "name", farmName)).isEqualTo(1);
        } finally {
            cleanup(username, email, farmName);
        }
    }

    private boolean confirmSucceeded(String token) {
        try {
            verification.confirm(token);
            return true;
        } catch (RuntimeException rejected) {
            return false;
        }
    }

    private String currentToken(String email) {
        byte[] encrypted = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o
                JOIN farm_registration_drafts d ON o.idempotency_key=d.email_key
                WHERE d.email=?
                """, byte[].class, email);
        String link = cipher.decrypt(encrypted).get("actionUrl");
        return link.substring(link.indexOf("#token=") + 7);
    }

    private void cleanup(String username, String email, String farmName) {
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM users WHERE email=?)", email);
        jdbc.update("DELETE FROM farm_subscriptions WHERE farm_id IN (SELECT f.id FROM farms f JOIN farm_memberships m ON m.farm_id=f.id JOIN users u ON u.id=m.user_id WHERE u.email=?)", email);
        jdbc.update("DELETE FROM farm_memberships WHERE user_id IN (SELECT id FROM users WHERE email=?)", email);
        jdbc.update("DELETE FROM farms WHERE name=?", farmName);
        jdbc.update("DELETE FROM users WHERE email=?", email);
        jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "farm-verify:" + username + ":%");
        jdbc.update("DELETE FROM farm_registration_drafts WHERE email=?", email);
    }

    private int count(String table, String field, String value) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + field + "=?", Integer.class, value);
    }
}
