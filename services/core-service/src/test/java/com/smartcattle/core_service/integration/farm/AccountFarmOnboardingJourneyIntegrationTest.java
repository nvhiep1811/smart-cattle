package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP journeys with actual auth, permissions and DB; mail is the encrypted test outbox only.
 * Paid period fixtures characterize expiry/reentry, not live checkout (separate settlement tests).
 */
@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.farm-creation.enabled=true",
        "app.farm.existing-worker-invitations-enabled=true"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountFarmOnboardingJourneyIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String PASSWORD = "JourneyPrivatePass123!";
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired UserActivityRecorder activity) {
        try {
            activity.flush();
        } finally {
            SCHEMA.drop(jdbc);
        }
    }
    @Autowired EmailOutboxPayloadCipher cipher;

    @Test void existingWorkerJoinsTwoOwnersThenLeavesOne() throws Exception {
        Actor a = freeOwner(), b = freeOwner(), worker = worker(a);
        jdbc.update("UPDATE users SET email=NULL WHERE id=?", worker.user());
        Map<String, Object> before = accountRow(worker.user());
        String username = (String) before.get("username");
        JsonNode invite = data(mvc.perform(post("/farms/{farm}/worker-invitations", b.farm())
                .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm()).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content(json.writeValueAsString(Map.of("channel", "CODE", "intent", "JOIN", "username", username))))
                .andExpect(status().isAccepted()));
        postJson("/account/worker-invitations/accept", worker.bearer(), Map.of("code", invite.path("code").asString()))
                .andExpect(status().isOk());
        for (UUID farm : new UUID[]{a.farm(), b.farm()}) readBarns(worker.bearer(), farm, 200);
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), worker.membership())
                .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        readBarns(worker.bearer(), a.farm(), 403);
        readBarns(worker.bearer(), b.farm(), 200);
        mvc.perform(get("/auth/me").header("Authorization", worker.bearer())).andExpect(status().isOk());
        assertThat(accountRow(worker.user())).isEqualTo(before);
    }

    @Test void ownerReturnsToFreeAndKeepsFarmAccessAfterTheGracePeriod() throws Exception {
        Account account = register();
        UUID farm = UUID.fromString(create(account).path("farmId").asString());
        jdbc.update("""
                UPDATE owner_plan_terms SET effective_at=CURRENT_TIMESTAMP-INTERVAL '400 days',
                    converted_at=CURRENT_TIMESTAMP-INTERVAL '370 days'
                WHERE owner_user_id=? AND price_vnd=0
                """, account.id());
        UUID paid = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,1240000,CURRENT_TIMESTAMP-INTERVAL '367 days',
                    CURRENT_TIMESTAMP-INTERVAL '2 days',policy,revision FROM owner_free_offer
                """, paid, account.id());
        summary(account, farm.toString(), "PAID");
        jdbc.update("UPDATE owner_plan_terms SET expires_at=CURRENT_TIMESTAMP-INTERVAL '8 days' WHERE id=?", paid);
        summary(account, farm.toString(), "FREE");
        readBarns(account.bearer(), farm, 200);
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, account.id());
        JsonNode login = data(postJson("/auth/login", null, Map.of("usernameOrEmail", username, "password", PASSWORD))
                .andExpect(status().isOk()));
        Account reentered = new Account(account.id(), "Bearer " + login.path("token").asString());
        summary(reentered, farm.toString(), "FREE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?",
                Integer.class, account.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE owner_user_id=?",
                Integer.class, account.id())).isEqualTo(2);
    }

    @Test void onboardingWithFirstFarmAlsoReceivesFreeTerm() throws Exception {
        String username = "legacy_journey_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        postJson("/onboarding/farms", null, Map.of("username", username, "email", email, "password", PASSWORD,
                "displayName", "Legacy Owner", "farmName", "Legacy chosen farm", "countryCode", "VN",
                "acceptedTerms", true))
                .andExpect(status().isAccepted());
        String token = verificationToken("farm_registration_drafts", email);
        JsonNode verified = data(postJson("/auth/email/verification/confirm", null, Map.of("token", token, "password", PASSWORD, "acceptedTerms", true))
                .andExpect(status().isOk()));
        Account account = new Account(UUID.fromString(verified.path("user").path("id").asString()), "Bearer " + verified.path("token").asString());
        postJson("/farms", account.bearer(), Map.of("name", "No duplicate Free"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Integer.class, account.id())).isEqualTo(1);
        postJson("/auth/email/verification/confirm", null, Map.of("token", token, "password", PASSWORD, "acceptedTerms", true)).andExpect(status().isBadRequest());
    }

    private Account register() throws Exception {
        String username = "journey_" + UUID.randomUUID().toString().substring(0, 12), email = username + "@example.test";
        postJson("/auth/registrations", null, Map.of("username", username, "email", email, "password", PASSWORD)).andExpect(status().isAccepted());
        JsonNode result = data(postJson("/auth/registrations/verify", null, Map.of("token", verificationToken("account_registration_drafts", email), "username", username, "password", PASSWORD))
                .andExpect(status().isOk()));
        return new Account(UUID.fromString(result.path("user").path("id").asString()), "Bearer " + result.path("token").asString());
    }
    private Actor freeOwner() throws Exception {
        Account account = register(); JsonNode created = create(account);
        return new Actor(account.id(), UUID.fromString(created.path("farmId").asString()),
                UUID.fromString(created.path("membershipId").asString()), account.bearer());
    }
    private JsonNode create(Account account) throws Exception {
        return data(postJson("/farms", account.bearer(), Map.of("name", "Journey farm")).andExpect(status().isCreated()));
    }
    private void summary(Account account, String farm, String state) throws Exception {
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", account.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value(state));
    }
    private ResultActions postJson(String route, String bearer, Object body) throws Exception {
        var request = post(route).with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body));
        if (bearer != null) request.header("Authorization", bearer);
        return mvc.perform(request);
    }
    private JsonNode data(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data"); }
    private void readBarns(String bearer, UUID farm, int expected) throws Exception {
        mvc.perform(get("/barns").header("Authorization", bearer).header("X-Farm-Id", farm)).andExpect(status().is(expected));
    }
    private String verificationToken(String table, String email) {
        // Table is an internal test constant, never request data. Secrets stay in the test process.
        byte[] payload = jdbc.queryForObject("SELECT e.secret_payload FROM email_outbox e JOIN " + table
                + " d ON d.email_key=e.idempotency_key WHERE d.email=?", byte[].class, email);
        String url = cipher.decrypt(payload).get("actionUrl");
        return url.substring(url.indexOf("#token=") + 7);
    }
    private record Account(UUID id, String bearer) { }
}
