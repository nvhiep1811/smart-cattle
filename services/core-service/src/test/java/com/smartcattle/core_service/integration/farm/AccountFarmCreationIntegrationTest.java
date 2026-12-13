package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.CreateRequest;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.UUID;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.farm-creation.enabled=true"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountFarmCreationIntegrationTest {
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
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired FarmEmailVerificationService legacyRegistration;
    @Autowired EmailOutboxPayloadCipher cipher;
    private User owner;

    @BeforeEach void verifiedAccountWithoutFarm() {
        String name = "setup_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("not-used").build());
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')",
                owner.getId(), owner.getEmail());
    }

    @Test void noDefaultPlanFailsClearly() throws Exception {
        jdbc.update("UPDATE service_plans SET formula=NULL WHERE is_default");
        create(UUID.randomUUID().toString(), "Unconfigured Free").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_POLICY_UNAVAILABLE"));
    }

    @Test void accountQuotaAndIdempotencyAreRechecked() throws Exception {
        String key = UUID.randomUUID().toString();
        create(key, "Free farm").andExpect(status().isCreated());
        create(key, "Different farm").andExpect(status().isConflict());
        create(UUID.randomUUID().toString(), "Extra free farm").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, owner.getId())).isEqualTo(1);
    }

    @Test void missingVerifiedOriginCannotCreateAnOwnerFarm() throws Exception {
        jdbc.update("DELETE FROM account_mailbox_proofs WHERE user_id=?", owner.getId());
        create(UUID.randomUUID().toString(), "Unproved free farm").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_REQUIRED"));
        create(UUID.randomUUID().toString(), "Unproved paid farm").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isZero();
    }

    @Test void workerCannotCreateOwnFarmUsingEmploymentAccount() throws Exception {
        jdbc.update("DELETE FROM account_mailbox_proofs WHERE user_id=?", owner.getId());
        UUID employer = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Employer farm')", employer);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), employer, owner.getId());
        create(UUID.randomUUID().toString(), "Own farm").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_REQUIRED"));
        create(UUID.randomUUID().toString(), "Paid farm").andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT farm_role FROM farm_memberships WHERE farm_id=? AND user_id=?",
                String.class, employer, owner.getId())).isEqualTo("FIELD_WORKER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, owner.getId())).isZero();
    }

    @Test void workerEmailProofDoesNotGrantOwnerOrigin() throws Exception {
        jdbc.update("UPDATE account_mailbox_proofs SET provenance='WORKER_EMAIL' WHERE user_id=?", owner.getId());
        create(UUID.randomUUID().toString(), "Worker paid setup").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void existingReceiptRemainsReplayableAcrossTheNewDto(int fingerprintVersion) throws Exception {
        UUID farm = UUID.randomUUID(), membership = UUID.randomUUID(), key = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Legacy result')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                membership, farm, owner.getId());
        String canonical = fingerprintVersion == 1
                ? "{\"name\":\"Legacy result\",\"address\":null,\"countryCode\":\"VN\",\"provinceCode\":null}"
                : "{\"name\":\"Legacy result\",\"address\":null,\"countryCode\":\"VN\",\"provinceCode\":null,\"activationMode\":\"FREE\"}";
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        jdbc.update("""
                INSERT INTO farm_creation_receipts(user_id,command_key,request_hash,authorizing_farm_id,farm_id,membership_id,fingerprint_version)
                VALUES (?,?,?,?,?,?,?)
                """, owner.getId(), key, hash, farm, farm, membership, fingerprintVersion);
        mvc.perform(post("/farms").header("Authorization", "Bearer " + tokens.generateToken(owner))
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Legacy result\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.farmId").value(farm.toString()));
        create(key.toString(), "Different legacy result").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isEqualTo(1);
    }

    @Test void registrationLinkGrantsOneFreeAccountTerm() {
        String username = "legacy_" + UUID.randomUUID().toString().substring(0, 8), email = username + "@example.test";
        legacyRegistration.register(new OnboardingRequest(username, email, "StrongPassword123!", "Owner",
                "Legacy signup farm", null, null, "VN"));
        byte[] encrypted = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o JOIN farm_registration_drafts d ON d.email_key=o.idempotency_key
                WHERE d.email=?
                """, byte[].class, email);
        String link = cipher.decrypt(encrypted).get("actionUrl");
        var result = legacyRegistration.confirm(link.substring(link.indexOf("#token=") + 7), "VerifiedPassword123!", true, true);
        assertThat(result.getToken()).isNotBlank();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM owner_free_allocations a JOIN users u ON u.id=a.owner_user_id WHERE u.email=?
                """, Integer.class, email)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM owner_plan_terms t JOIN users u ON u.id=t.owner_user_id
                WHERE u.email=? AND t.price_vnd=0 AND t.herd_size=50 AND t.expires_at IS NULL
                  AND t.policy_snapshot @> '{"schemaVersion":3}'
                """, Integer.class, email)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "CODE"})
    void invitedWorkerActivatesAndLogsInWithoutBecomingOwner(String channel) throws Exception {
        var json = JsonMapper.builder().build();
        String creation = create(UUID.randomUUID().toString(), "Employer").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String farm = json.readTree(creation).get("data").get("farmId").asString();
        String username = "worker_" + UUID.randomUUID().toString().substring(0, 8);
        String email = "EMAIL".equals(channel) ? username + "@example.test" : null;
        String response = mvc.perform(post("/farms/{farmId}/workers", farm)
                .header("Authorization", "Bearer " + tokens.generateToken(owner)).header("X-Farm-Id", farm)
                .with(request -> { request.setRemoteAddr(owner.getId().toString()); return request; })
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                        new CreateRequest(
                                username, email, "Invited worker"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var worker = json.readTree(response).get("data");
        String secret;
        if (email == null) {
            secret = worker.get("activationCode").get("code").asString();
            assertThat(jdbc.queryForObject("SELECT email FROM users WHERE username=?", String.class, username)).isNull();
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM email_outbox o JOIN farm_worker_invitations i ON i.email_key=o.idempotency_key
                    WHERE i.user_id=?
                    """, Integer.class, UUID.fromString(worker.get("userId").asString()))).isZero();
        } else {
            byte[] encrypted = jdbc.queryForObject("""
                    SELECT o.secret_payload FROM email_outbox o JOIN farm_worker_invitations i ON i.email_key=o.idempotency_key
                    JOIN users u ON u.id=i.user_id WHERE u.email=? AND i.status='PENDING'
                    """, byte[].class, email);
            String link = cipher.decrypt(encrypted).get("actionUrl");
            secret = link.substring(link.indexOf("#token=") + 7);
        }
        String password = "StrongWorkerPassword123!";
        String accept = email == null ? "/auth/worker-activations/accept" : "/auth/worker-invitations/accept";
        String field = email == null ? "code" : "token";
        mvc.perform(post(accept).with(request -> { request.setRemoteAddr(username); return request; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(field, secret, "password", password))))
                .andExpect(status().isOk());
        String login = mvc.perform(post("/auth/login").with(request -> { request.setRemoteAddr(username); return request; })
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                        Map.of("usernameOrEmail", username, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + json.readTree(login).get("data").get("token").asString();
        mvc.perform(get("/farms/{farmId}", farm).header("Authorization", bearer))
                .andExpect(status().isOk());
        mvc.perform(post("/farms").header("Authorization", bearer).header("Idempotency-Key", UUID.randomUUID())
                .with(request -> { request.setRemoteAddr(username); return request; })
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Not allowed\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OWNER_ACCOUNT_REQUIRED"));
    }

    private ResultActions create(String key, String name) throws Exception {
        return mvc.perform(post("/farms").header("Authorization", "Bearer " + tokens.generateToken(owner))
                .with(request -> { request.setRemoteAddr(owner.getId().toString()); return request; })
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\"}"));
    }
}
