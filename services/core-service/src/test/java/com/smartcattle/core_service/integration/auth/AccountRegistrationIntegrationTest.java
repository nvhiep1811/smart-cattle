package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.UUID;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.sql.Timestamp;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.account-onboarding.enabled=true")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountRegistrationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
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

    @Test void verificationCreatesAnAccountWithoutFarmAndAllowsLoginRefreshAndSelfProfile() throws Exception {
        String username = "account_" + UUID.randomUUID().toString().substring(0, 8);
        String email = username + "@example.test";
        mvc.perform(post("/auth/registrations").contentType(MediaType.APPLICATION_JSON).content("""
                {"username":"%s","email":"%s","password":"StrongPassword123!","displayName":"Account owner"}
                """.formatted(username, email))).andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, username)).isZero();
        byte[] encrypted = jdbc.queryForObject("""
                SELECT e.secret_payload FROM email_outbox e JOIN account_registration_drafts d ON d.email_key=e.idempotency_key
                WHERE d.username=?
                """, byte[].class, username);
        String action = cipher.decrypt(encrypted).get("actionUrl");
        String token = action.substring(action.indexOf("#token=") + 7);
        mvc.perform(post("/auth/registrations/verify").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("token", token)))).andExpect(status().isBadRequest());
        String body = mvc.perform(post("/auth/registrations/verify").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("token", token, "username", username, "password", "VerifiedPassword123!"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.memberships").isEmpty())
                .andReturn().getResponse().getContentAsString();
        var auth = JsonMapper.builder().build().readTree(body).get("data");
        String bearer = "Bearer " + auth.get("token").asString();
        UUID id = UUID.fromString(auth.get("user").get("id").asString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM owner_free_allocations a
                JOIN owner_plan_terms t USING (owner_user_id)
                WHERE a.owner_user_id=? AND a.farm_id IS NULL AND t.price_vnd=0 AND t.expires_at IS NULL
                """, Integer.class, id)).isEqualTo(1);
        mvc.perform(get("/auth/me").header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + auth.get("refreshToken").asString() + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.memberships").isEmpty());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("usernameOrEmail", email, "password", "StrongPassword123!"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"usernameOrEmail\":\"" + email + "\",\"password\":\"VerifiedPassword123!\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.memberships").isEmpty());
        mvc.perform(post("/auth/registrations/verify").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("token", token, "username", username, "password", "VerifiedPassword123!"))))
                .andExpect(status().isBadRequest());
    }

    @Test void verificationRequiresTheOriginalUsernameAndAcceptsAPasswordOnlyAtConfirmation() throws Exception {
        String username = "account_" + UUID.randomUUID().toString().substring(0, 8);
        String email = username + "@example.test";
        mvc.perform(post("/auth/registrations").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("username", username, "email", email))))
                .andExpect(status().isAccepted());
        String secret = token(email);
        verify(secret, username + "_other").andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email=?", Integer.class, email)).isZero();
        verify(secret, username).andExpect(status().isOk());
    }

    @Test void knownIdentityReceivesTheSameNeutralReplyWithoutBeingModified() throws Exception {
        String username = "known_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password,display_name,enabled,email_verified) VALUES (?,?,?,'old-hash','Original',true,true)",
                id, username, email);
        String known = register(username, email).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String fresh = register("fresh_" + UUID.randomUUID().toString().substring(0, 8), "fresh_" + UUID.randomUUID() + "@example.test")
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertThat(known).isEqualTo(fresh);
        assertThat(jdbc.queryForObject("SELECT password FROM users WHERE id=?", String.class, id)).isEqualTo("old-hash");
        assertThat(jdbc.queryForObject("SELECT display_name FROM users WHERE id=?", String.class, id)).isEqualTo("Original");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_registration_drafts WHERE email=?", Integer.class, email)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_mailbox_proofs WHERE user_id=?", Integer.class, id)).isZero();
    }

    @Test void resendRevokesOldTokenAndNeverExtendsTheDraftLifetime() throws Exception {
        String username = "resend_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        register(username, email).andExpect(status().isAccepted());
        String oldToken = token(email);
        Instant bound = Instant.now().plusSeconds(1200).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE account_registration_drafts SET expires_at=?,token_expires_at=? WHERE email=?",
                Timestamp.from(bound), Timestamp.from(bound), email);
        mvc.perform(post("/auth/registrations/resend").with(request -> { request.setRemoteAddr(username); return request; })
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("email", email))))
                .andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT token_expires_at FROM account_registration_drafts WHERE email=?", Timestamp.class, email)
                .toInstant()).isEqualTo(bound);
        verify(oldToken, username).andExpect(status().isBadRequest());
        verify(token(email), username).andExpect(status().isOk());
    }

    @Test void expiredTokenCannotCreateAccount() throws Exception {
        String username = "expired_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        register(username, email).andExpect(status().isAccepted());
        String secret = token(email);
        jdbc.update("UPDATE account_registration_drafts SET token_expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE email=?", email);
        verify(secret, username).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email=?", Integer.class, email)).isZero();
    }

    @Test void registrationRetainsStrictJsonAndBoundsAllThreePublicBodies() throws Exception {
        for (String body : new String[]{"{\"username\":123}", "{\"email\":true}", "{\"role\":\"FARM_OWNER\"}", "[]"}) {
            mvc.perform(post("/auth/registrations").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        for (String path : new String[]{"/auth/registrations", "/auth/registrations/verify", "/auth/registrations/resend"}) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("x".repeat(16385)))
                    .andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"));
        }
    }

    @Test void targetThrottleCannotBeBypassedByChangingClientIp() throws Exception {
        String username = "throttle_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        for (int count = 0; count < 3; count++) register(username, email).andExpect(status().isAccepted());
        register(username, email).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_registration_drafts WHERE email=?", Integer.class, email)).isEqualTo(1);
    }

    private ResultActions register(String username, String email) throws Exception {
        return mvc.perform(post("/auth/registrations").contentType(MediaType.APPLICATION_JSON)
                .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                .content(json(Map.of("username", username, "email", email, "password", "StrongPassword123!"))));
    }

    private ResultActions verify(String token, String username) throws Exception {
        return mvc.perform(post("/auth/registrations/verify").contentType(MediaType.APPLICATION_JSON)
                .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                .content(json(Map.of("token", token, "username", username, "password", "VerifiedPassword123!"))));
    }

    private String token(String email) {
        byte[] encrypted = jdbc.queryForObject("""
                SELECT e.secret_payload FROM email_outbox e JOIN account_registration_drafts d ON d.email_key=e.idempotency_key
                WHERE d.email=?
                """, byte[].class, email);
        String link = cipher.decrypt(encrypted).get("actionUrl");
        return link.substring(link.indexOf("#token=") + 7);
    }

    private String json(Object value) { return JsonMapper.builder().build().writeValueAsString(value); }
}
