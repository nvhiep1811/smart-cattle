package com.smartcattle.core_service.integration.foundation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Propagation;
import java.util.Map;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.account-onboarding.enabled=true"})
@AutoConfigureMockMvc
@Transactional
class FoundationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    private JsonNode onboard() throws Exception {
        String name = "verify_" + UUID.randomUUID().toString().replace("-", "");
        String body = json.writeValueAsString(Map.of("username", name,
                "email", name + "@example.test", "password", "StrongPass!123", "farmName", "Test farm"));
        String result = mvc.perform(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; })
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(result).path("data");
    }

    @Test void onboardingCreatesOwnerAndFarmAtomically() throws Exception {
        JsonNode auth = onboard();
        assertThat(auth.path("user").path("memberships").size()).isEqualTo(1);
        assertThat(auth.path("user").path("memberships").get(0).path("role").asText()).isEqualTo("FARM_OWNER");
        assertThat(auth.path("user").path("platformRole").isNull()).isTrue();
        UUID owner = UUID.fromString(auth.at("/user/id").asText());
        UUID farm = UUID.fromString(auth.at("/user/memberships/0/farmId").asText());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM owner_free_allocations a
                JOIN owner_plan_terms t USING (owner_user_id)
                WHERE a.owner_user_id=? AND a.farm_id=? AND t.price_vnd=0 AND t.expires_at IS NULL
                """, Integer.class, owner, farm)).isEqualTo(1);
    }

    @Test void ownerCannotReadOrModifyAnotherFarm() throws Exception {
        JsonNode a = onboard(), b = onboard();
        String farmA = a.path("user").path("memberships").get(0).path("farmId").asText();
        String farmB = b.path("user").path("memberships").get(0).path("farmId").asText();
        String token = a.path("token").asText();
        mvc.perform(get("/farms/" + farmA).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/farms/" + farmB).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(patch("/farms/" + farmB).header("Authorization", "Bearer " + token)
                .contentType("application/json").content("{\"name\":\"Hijacked\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/farms/" + farmA)).andExpect(status().isUnauthorized());
    }

    @Test void disabledMembershipAndPlatformAdminDoNotBypassFarmScope() throws Exception {
        JsonNode a = onboard();
        String farm = a.path("user").path("memberships").get(0).path("farmId").asText();
        String token = a.path("token").asText();
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=?", UUID.fromString(farm));
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?", UUID.fromString(a.path("user").path("id").asText()));
        entityManager.clear();
        mvc.perform(get("/farms/" + farm).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test void workerCanReadButCannotModifyFarm() throws Exception {
        JsonNode a = onboard();
        String farm = a.path("user").path("memberships").get(0).path("farmId").asText();
        String token = a.path("token").asText();
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=?", UUID.fromString(farm));
        entityManager.clear();
        mvc.perform(get("/farms/" + farm).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(patch("/farms/" + farm).header("Authorization", "Bearer " + token)
                .contentType("application/json").content("{\"name\":\"Changed\"}")).andExpect(status().isForbidden());
    }

    @Test void suspendedFarmAndConflictingHeaderAreRejected() throws Exception {
        JsonNode auth = onboard();
        String farm = auth.path("user").path("memberships").get(0).path("farmId").asText();
        String bearer = "Bearer " + auth.path("token").asText();
        mvc.perform(get("/farms/" + farm).header("Authorization", bearer).header("X-Farm-Id", UUID.randomUUID()))
                .andExpect(status().isBadRequest());
        jdbc.update("update farms set status='SUSPENDED' where id=?", UUID.fromString(farm));
        entityManager.clear();
        mvc.perform(get("/farms/" + farm).header("Authorization", bearer)).andExpect(status().isForbidden());
    }

    @Test void replayingRotatedRefreshRevokesAccess() throws Exception {
        JsonNode auth = onboard();
        String body = json.writeValueAsString(Map.of("refreshToken", auth.path("refreshToken").asText()));
        String result = mvc.perform(post("/auth/refresh").contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode rotated = json.readTree(result).path("data");
        assertThat(rotated.path("refreshToken").asText()).isNotBlank().isNotEqualTo(auth.path("refreshToken").asText());
        String bearer = "Bearer " + rotated.path("token").asText();
        mvc.perform(get("/auth/me").header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(post("/auth/refresh").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/logout-all").header("Authorization", "Bearer " + auth.path("token").asText()))
                .andExpect(status().isUnauthorized());
    }

    @Test void logoutAllInvalidatesActiveAccess() throws Exception {
        JsonNode auth = onboard();
        String bearer = "Bearer " + auth.path("token").asText();
        mvc.perform(post("/auth/logout-all").header("Authorization", bearer)).andExpect(status().isOk());
        entityManager.flush(); entityManager.clear();
        mvc.perform(get("/auth/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test void duplicateAndMalformedRegistrationUseConsistentErrors() throws Exception {
        JsonNode auth = onboard();
        String body = json.writeValueAsString(Map.of("username", auth.path("user").path("username").asText(),
                "email", auth.path("user").path("email").asText(), "password", "StrongPass!123", "farmName", "Duplicate", "acceptedTerms", true));
        mvc.perform(post("/onboarding/farms").contentType("application/json").content(body))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_REQUIRED"))
                .andExpect(jsonPath("$.data.status").value("EMAIL_VERIFICATION_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class,
                auth.path("user").path("username").asText())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_registration_drafts WHERE username=?", Integer.class,
                auth.path("user").path("username").asText())).isZero();
        mvc.perform(post("/onboarding/farms").contentType("application/json").content("{\"farmName\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test void loginRateLimitCannotBeBypassedWithForwardedHeaders() throws Exception {
        String address = "test_rate_" + UUID.randomUUID();
        String identifier = "missing_" + UUID.randomUUID();
        String body = "{\"usernameOrEmail\":\"" + identifier + "\",\"password\":\"WrongPass!123\"}";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                    .header("X-Forwarded-For", UUID.randomUUID().toString()).contentType("application/json")
                    .content(body))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                .header("X-Forwarded-For", UUID.randomUUID().toString()).contentType("application/json")
                .content(body))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    @Test void distributedFailuresLimitRepeatSourcesButLeaveCleanSourcesAvailable() throws Exception {
        JsonNode auth = onboard();
        String username = auth.path("user").path("username").asText();
        String body = json.writeValueAsString(Map.of("usernameOrEmail", username, "password", "WrongPass!123"));

        for (int attempt = 0; attempt < 5; attempt++) {
            String address = "account_rate_" + username + "_" + attempt;
            mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                            .contentType("application/json").content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }

        mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr("account_rate_" + username + "_0"); return r; })
                        .contentType("application/json").content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));

        String valid = json.writeValueAsString(Map.of("usernameOrEmail", username, "password", "StrongPass!123"));
        mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr("clean_" + username); return r; })
                        .contentType("application/json").content(valid))
                .andExpect(status().isOk());
    }

    @Test void passwordLoginThrottleCannotBeBypassedBySwitchingUsernameAndEmail() throws Exception {
        JsonNode auth = onboard();
        String username = auth.path("user").path("username").asText();
        String email = auth.path("user").path("email").asText();

        for (int attempt = 0; attempt < 5; attempt++) {
            String identifier = attempt % 2 == 0 ? username : email;
            String body = json.writeValueAsString(Map.of("usernameOrEmail", identifier, "password", "WrongPass!123"));
            mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr("alias_rate_" + username); return r; })
                            .contentType("application/json").content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }

        String body = json.writeValueAsString(Map.of("usernameOrEmail", email, "password", "WrongPass!123"));
        mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr("alias_rate_" + username); return r; })
                        .contentType("application/json").content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    @Test void successfulPasswordLoginClearsAccountFailureBucket() throws Exception {
        JsonNode auth = onboard();
        String username = auth.path("user").path("username").asText();
        String wrongBody = json.writeValueAsString(Map.of("usernameOrEmail", username, "password", "WrongPass!123"));
        String correctBody = json.writeValueAsString(Map.of("usernameOrEmail", username, "password", "StrongPass!123"));

        for (int attempt = 0; attempt < 4; attempt++) {
            String address = "account_clear_before_" + UUID.randomUUID();
            mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                            .contentType("application/json").content(wrongBody))
                    .andExpect(status().isUnauthorized());
        }

        mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr("account_clear_success_" + UUID.randomUUID()); return r; })
                        .contentType("application/json").content(correctBody))
                .andExpect(status().isOk());

        for (int attempt = 0; attempt < 4; attempt++) {
            String address = "account_clear_after_" + UUID.randomUUID();
            mvc.perform(post("/auth/login").with(r -> { r.setRemoteAddr(address); return r; })
                            .contentType("application/json").content(wrongBody))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test void publicPasskeyLoginOptionsHasAnEndpointSpecificRateLimit() throws Exception {
        String address = "passkey_options_" + UUID.randomUUID();
        for (int attempt = 0; attempt < 10; attempt++) {
            mvc.perform(post("/auth/passkey/login-options")
                            .with(r -> { r.setRemoteAddr(address); return r; })
                            .contentType("application/json").content("{}"))
                    .andExpect(status().isOk());
        }

        mvc.perform(post("/auth/passkey/login-options")
                        .with(r -> { r.setRemoteAddr(address); return r; })
                        .contentType("application/json").content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void failedDefaultSubscriptionRollsBackEntireOnboarding() throws Exception {
        int before = jdbc.queryForObject("select count(*) from users", Integer.class);
        jdbc.update("update service_plans set status='DISABLED' where is_default=true");
        try {
            String name = "rollback_" + UUID.randomUUID().toString().replace("-", "");
            String body = json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                    "password", "StrongPass!123", "farmName", "Rollback farm"));
            mvc.perform(post("/test/farms").contentType("application/json").content(body))
                    .andExpect(status().isServiceUnavailable());
            assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from farms where name='Rollback farm'", Integer.class)).isZero();
        } finally {
            jdbc.update("update service_plans set status='ACTIVE' where is_default=true");
        }
    }
}
