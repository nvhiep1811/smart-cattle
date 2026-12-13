package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.account-onboarding.enabled=true","app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmEnrollmentAtomicityIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired OnboardingService onboarding;
    @Autowired FarmEmailVerificationService verification;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean FarmSubscriptionEnrollment subscriptions;
    @MockitoSpyBean VerifiedAccountSessions sessions;

    @Test void failedEnrollmentRollsBackIdentityAndFarmAndKeepsVerificationRetryable() {
        Registration draft = register();
        FarmSubscriptionEnrollment target = AopTestUtils.getUltimateTargetObject(subscriptions);
        doThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE)).doCallRealMethod().when(target).enroll(any());
        failsWithoutPartialWrites(draft);
        confirmsAllSideEffectsOnce(draft);
    }

    @Test void failedSessionIssuanceRestoresEnrollmentOutboxAndDeletedVerificationDraft() {
        Registration draft = register();
        VerifiedAccountSessions target = AopTestUtils.getUltimateTargetObject(sessions);
        doThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE)).doCallRealMethod().when(target).issue(any(), anyBoolean());
        failsWithoutPartialWrites(draft);
        confirmsAllSideEffectsOnce(draft);
    }

    private Registration register() {
        String username = "atomic_" + UUID.randomUUID().toString().substring(0, 8);
        String email = username + "@example.test", farm = "Atomic " + username;
        onboarding.register(new OnboardingRequest(username, email, "StrongPassword123!", "Owner", farm, null, null, "VN"));
        String key = jdbc.queryForObject("SELECT email_key FROM farm_registration_drafts WHERE username=?", String.class, username);
        byte[] encrypted = jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, key);
        String link = cipher.decrypt(encrypted).get("actionUrl");
        return new Registration(username, farm, key, link.substring(link.indexOf("#token=") + 7));
    }

    private void failsWithoutPartialWrites(Registration draft) {
        assertThatThrownBy(() -> verification.confirm(draft.token(), "VerifiedPassword123!", true, true)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, draft.username())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms WHERE name=?", Integer.class, draft.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_registration_drafts WHERE username=?", Integer.class, draft.username())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, draft.emailKey())).isNotEmpty();
    }

    private void confirmsAllSideEffectsOnce(Registration draft) {
        AuthResponse response = verification.confirm(draft.token(), "VerifiedPassword123!", true, true);
        assertThat(response.getToken()).isNotBlank();
        assertThat(response.getRefreshToken()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, draft.username())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms WHERE name=?", Integer.class, draft.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships m JOIN users u ON u.id=m.user_id WHERE u.username=?", Integer.class, draft.username())).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM owner_plan_terms t JOIN users u ON u.id=t.owner_user_id
                WHERE u.username=? AND t.price_vnd=0 AND t.expires_at IS NULL
                """, Integer.class, draft.username())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens r JOIN users u ON u.id=r.user_id WHERE u.username=?", Integer.class, draft.username())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_registration_drafts WHERE username=?", Integer.class, draft.username())).isZero();
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?", byte[].class, draft.emailKey())).isNull();
        assertThatThrownBy(() -> verification.confirm(draft.token(), "VerifiedPassword123!", true, true)).isInstanceOf(AppException.class);
    }

    private record Registration(String username, String farm, String emailKey, String token) { }
}
