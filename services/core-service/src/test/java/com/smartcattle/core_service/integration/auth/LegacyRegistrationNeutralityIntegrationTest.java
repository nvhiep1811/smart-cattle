package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Keep legacy clients and valid drafts working without reopening account enumeration. */
@SpringBootTest(properties = {"app.farm-creation.enabled=true",
        "app.account-onboarding.enabled=true",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LegacyRegistrationNeutralityIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired UserActivityRecorder activity) {
        try {
            activity.flush();
        } finally {
            SCHEMA.drop(jdbc);
        }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailOutboxPayloadCipher cipher;
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void bothRegistrationEntriesAreNeutralForExistingUsernamesAndExistingEmails() throws Exception {
        for (String route : new String[]{"/onboarding/farms", "/auth/registrations"}) {
            String knownName = name(), knownEmail = knownName + "@example.test";
            UUID user = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO users(id,username,email,password,display_name,enabled,email_verified)
                    VALUES (?,?,?,'existing-hash','Existing account',true,true)
                    """, user, knownName, knownEmail);
            Map<String, Object> before = jdbc.queryForMap("SELECT * FROM users WHERE id=?", user);
            String freshName = name(), freshEmail = freshName + "@example.test";
            String fresh = register(route, freshName, freshEmail).andExpect(status().isAccepted())
                    .andReturn().getResponse().getContentAsString();
            String usernameCollision = register(route, knownName, name() + "@example.test")
                    .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
            String emailCollision = register(route, name(), knownEmail)
                    .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
            assertThat(usernameCollision).isEqualTo(fresh);
            assertThat(emailCollision).isEqualTo(fresh);
            assertThat(jdbc.queryForMap("SELECT * FROM users WHERE id=?", user)).isEqualTo(before);
            assertThat(jdbc.queryForObject("""
                    SELECT (SELECT count(*) FROM farm_registration_drafts WHERE username=? OR email=?)
                         + (SELECT count(*) FROM account_registration_drafts WHERE username=? OR email=?)
                    """, Integer.class, knownName, knownEmail, knownName, knownEmail)).isZero();
        }
    }

    @Test
    void aRepeatedPendingLegacyRegistrationIsNeutralAndDoesNotRotateItsLiveCapability() throws Exception {
        String username = name(), email = username + "@example.test";
        String first = register("/onboarding/farms", username, email).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> original = jdbc.queryForMap("SELECT * FROM farm_registration_drafts WHERE email=?", email);
        String again = register("/onboarding/farms", username, email).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        assertThat(again).isEqualTo(first);
        assertThat(jdbc.queryForMap("SELECT * FROM farm_registration_drafts WHERE email=?", email)).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, original.get("email_key"))).isEqualTo(1);
        String proof = token(email);
        var preview = request("/auth/email/verification/preview", Map.of("token", proof))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(username))
                .andExpect(jsonPath("$.data.farmName").value("Legacy compatibility farm"))
                .andReturn().getResponse();
        assertThat(preview.getHeader("Cache-Control")).contains("no-store");
        assertThat(preview.getContentAsString()).doesNotContain(proof, "password", "StrongPass!123");
        request("/auth/email/verification/confirm", Map.of("token", proof, "password", "VerifiedPassword123!",
                "acceptedTerms", false)).andExpect(status().isBadRequest());
        request("/auth/email/verification/confirm", Map.of("token", proof))
                .andExpect(status().isBadRequest());
        confirm(proof).andExpect(status().isOk());
        request("/auth/login", Map.of("usernameOrEmail", email, "password", "StrongPass!123"))
                .andExpect(status().isUnauthorized());
        request("/auth/login", Map.of("usernameOrEmail", email, "password", "VerifiedPassword123!"))
                .andExpect(status().isOk());
    }

    @Test
    void resendOfPreUpgradeDraftNeverActivatesItsLegacyPassword(@Autowired PasswordService passwords) throws Exception {
        String username = name(), email = username + "@example.test";
        register("/onboarding/farms", username, email).andExpect(status().isAccepted());
        String oldToken = token(email);
        String oldPassword = "OldDraftPassword123!";
        assertThat(jdbc.update("UPDATE farm_registration_drafts SET password_hash=? WHERE email=?",
                passwords.encode(oldPassword), email)).isEqualTo(1);
        request("/auth/email/verification/resend", Map.of("email", email)).andExpect(status().isOk());
        String replacement = token(email);
        assertThat(replacement).isNotEqualTo(oldToken);
        confirm(replacement).andExpect(status().isOk());
        request("/auth/login", Map.of("usernameOrEmail", email, "password", oldPassword))
                .andExpect(status().isUnauthorized());
        request("/auth/login", Map.of("usernameOrEmail", email, "password", "VerifiedPassword123!"))
                .andExpect(status().isOk());
    }

    @Test
    void legacyResendKeepsItsNeutralReplyAndValidConfirmationWithoutExtendingDraftLife() throws Exception {
        String username = name(), email = username + "@example.test";
        register("/onboarding/farms", username, email).andExpect(status().isAccepted());
        String oldToken = token(email);
        Instant bound = Instant.now().plusSeconds(1200).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_registration_drafts SET expires_at=?,token_expires_at=? WHERE email=?",
                Timestamp.from(bound), Timestamp.from(bound), email);
        String pending = request("/auth/email/verification/resend", Map.of("email", email))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String unknown = request("/auth/email/verification/resend", Map.of("email", name() + "@example.test"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(pending).isEqualTo(unknown);
        assertThat(jdbc.queryForObject("SELECT token_expires_at FROM farm_registration_drafts WHERE email=?",
                Timestamp.class, email).toInstant()).isEqualTo(bound);
        String replacement = token(email);
        assertThat(replacement).isNotEqualTo(oldToken);
        confirm(oldToken).andExpect(status().isBadRequest());
        confirm(replacement).andExpect(status().isOk());
        confirm(replacement).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, username)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_registration_drafts WHERE email=?", Integer.class, email)).isZero();
    }

    @Test
    void changingIpOrRegistrationEntryCannotBypassTheSameNormalizedEmailTargetLimit() throws Exception {
        String username = name(), email = username + "@example.test";
        register("/auth/registrations", username, email).andExpect(status().isAccepted());
        register("/onboarding/farms", name(), email.toUpperCase(Locale.ROOT)).andExpect(status().isAccepted());
        register("/auth/registrations", name(), email).andExpect(status().isAccepted());
        register("/onboarding/farms", name(), email).andExpect(status().isTooManyRequests());
    }

    private String name() { return "legacy_" + UUID.randomUUID().toString().replace("-", ""); }

    private ResultActions register(String route, String username, String email) throws Exception {
        return request(route, "/onboarding/farms".equals(route)
                // The farm sign-up asks the terms to be accepted (sign-up page, 2026-11-09).
                ? Map.of("username", username, "email", email, "password", "StrongPass!123",
                        "farmName", "Legacy compatibility farm", "acceptedTerms", true)
                : Map.of("username", username, "email", email, "password", "StrongPass!123"));
    }

    private ResultActions request(String route, Map<String, ?> payload) throws Exception {
        return mvc.perform(post(route).with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                .contentType("application/json").content(json.writeValueAsString(payload)));
    }

    private ResultActions confirm(String token) throws Exception {
        return request("/auth/email/verification/confirm", Map.of("token", token, "password", "VerifiedPassword123!", "acceptedTerms", true));
    }

    private String token(String email) {
        byte[] payload = jdbc.queryForObject("""
                SELECT e.secret_payload FROM email_outbox e JOIN farm_registration_drafts d ON d.email_key=e.idempotency_key
                WHERE d.email=?
                """, byte[].class, email);
        String link = cipher.decrypt(payload).get("actionUrl");
        return link.substring(link.indexOf("#token=") + 7);
    }
}
