package com.smartcattle.core_service.domain.farm;

import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.domain.farm.service.FarmRegistrationDraftCleanupService;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.account-onboarding.enabled=true",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmEmailVerificationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource static void bindOwnedSchema(DynamicPropertyRegistry properties) {
        SCHEMA.bind(properties);
    }

    @AfterAll static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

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
            assertThat(verification.confirm(token, "VerifiedPassword123!", true, true).getToken()).isNotBlank();
            assertThat(count("users", "email", email)).isEqualTo(1);
            assertThat(count("farms", "name", "Farm " + suffix)).isEqualTo(1);
            assertThatThrownBy(() -> verification.confirm(token, "VerifiedPassword123!", true, true)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key LIKE ?",
                    byte[].class, "farm-verify:" + username + ":%")) .isNull();
        } finally {
            cleanupDraft(username, email);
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
            assertThatThrownBy(() -> verification.confirm(oldToken, "VerifiedPassword123!", true, true)).isInstanceOf(RuntimeException.class);
            assertThat(verification.confirm(currentToken(email), "VerifiedPassword123!", true, true).getToken()).isNotBlank();
        } finally {
            cleanupDraft(username, email);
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
            assertThatThrownBy(() -> verification.confirm(token, "VerifiedPassword123!", true, true)).isInstanceOf(RuntimeException.class);
            jdbc.update("UPDATE farm_registration_drafts SET expires_at=now()-interval '1 second' WHERE email=?",
                    email);
            cleanupService.cleanup();
            assertThat(count("farm_registration_drafts", "email", email)).isZero();
            assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key LIKE ?",
                    byte[].class, "farm-verify:" + username + ":%")).isNull();
            onboarding.register(request);
            assertThat(count("farm_registration_drafts", "email", email)).isEqualTo(1);
        } finally {
            cleanupDraft(username, email);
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
            cleanupDraft(username, email);
        }
    }

    @Test
    void verifiedFarmKeepsOwnerPhoneHerdSizeAndTermsConsent() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "profile_" + suffix;
        String email = username + "@example.test";
        String farmName = "Farm " + suffix;
        try {
            onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!", "Owner", farmName,
                    null, "01", "VN", "0912 345 678", OnboardingRequest.HerdSize.FROM_50_TO_200, true));
            verification.confirm(currentToken(email), "VerifiedPassword123!", true, true);
            var profile = jdbc.queryForMap("""
                    SELECT p.phone, p.herd_size, p.terms_version, p.terms_accepted_at, p.owner_user_id=u.id AS owner
                    FROM farm_registration_profiles p JOIN farms f ON f.id=p.farm_id
                    JOIN users u ON u.email=? WHERE f.name=?
                    """, email, farmName);
            assertThat(profile.get("phone")).isEqualTo("+84912345678");
            assertThat(profile.get("herd_size")).isEqualTo("FROM_50_TO_200");
            assertThat(profile.get("terms_version")).isNotNull();
            assertThat(profile.get("terms_accepted_at")).isNotNull();
            assertThat(profile.get("owner")).isEqualTo(true);
        } finally {
            cleanupDraft(username, email);
        }
    }

    @Test
    void signupWithoutTermsConsentLeavesNoDraft() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "noterms_" + suffix;
        String email = username + "@example.test";
        assertThatThrownBy(() -> onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!",
                "Owner", "Farm " + suffix, null, null, "VN", null, null, false)))
                .isInstanceOf(RuntimeException.class);
        assertThat(count("farm_registration_drafts", "email", email)).isZero();
    }

    @Test
    void signupAbroadKeepsInternationalPhone() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "abroad_" + suffix;
        String email = username + "@example.test";
        try {
            onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!", "Owner", "Farm " + suffix,
                    "Chiang Mai", null, "TH", "+66 (81) 234-5678", null, true));
            assertThat(jdbc.queryForObject("SELECT phone FROM farm_registration_drafts WHERE email=?", String.class,
                    email)).isEqualTo("+66812345678");
        } finally {
            cleanupDraft(username, email);
        }
    }

    @Test
    void signupAbroadRejectsLocalNumberWithoutCountryCode() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "abroadlocal_" + suffix;
        String email = username + "@example.test";
        assertThatThrownBy(() -> onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!",
                "Owner", "Farm " + suffix, null, null, "TH", "081 234 5678", null, true)))
                .isInstanceOf(RuntimeException.class);
        assertThat(count("farm_registration_drafts", "email", email)).isZero();
    }

    @Test
    void signupRejectsPhoneOutsideVietnameseMobileFormat() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "badphone_" + suffix;
        String email = username + "@example.test";
        assertThatThrownBy(() -> onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!",
                "Owner", "Farm " + suffix, null, null, "VN", "12345", null, true)))
                .isInstanceOf(RuntimeException.class);
        assertThat(count("farm_registration_drafts", "email", email)).isZero();
    }

    private boolean confirmSucceeded(String token) {
        try {
            verification.confirm(token, "VerifiedPassword123!", true, true);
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

    private void cleanupDraft(String username, String email) {
        // Verified owners have an immutable allocation proof; drop the owned schema after the class.
        jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "farm-verify:" + username + ":%");
        jdbc.update("DELETE FROM farm_registration_drafts WHERE email=?", email);
    }

    private int count(String table, String field, String value) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + field + "=?", Integer.class, value);
    }
}
