package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@Transactional
class FarmWorkerManagementIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired FarmRepository farms;
    @Autowired FarmMembershipRepository memberships;
    @Autowired JwtService jwt;
    @Autowired PasswordResetRedisService resetTokens;
    @Autowired PasswordService passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailOutboxPayloadCipher emailCipher;
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired EntityManager em;
    private final ObjectMapper json = new ObjectMapper();
    private final String loginTestIp = "198.18." + ThreadLocalRandom.current().nextInt(256)
            + "." + ThreadLocalRandom.current().nextInt(256);

    private RequestPostProcessor isolatedLoginClient() {
        return request -> {
            request.setRemoteAddr(loginTestIp);
            return request;
        };
    }

    private User account(PlatformRole role) {
        String username = "worker_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(username).email(username + "@example.test")
                .password("unused-hash").displayName("Fixture").platformRole(role).enabled(true).build());
    }

    private Farm farm(User owner) {
        Farm farm = new Farm();
        farm.setName("Fixture farm");
        farm = farms.saveAndFlush(farm);
        membership(farm, owner, FarmRole.FARM_OWNER);
        return farm;
    }

    private FarmMembership membership(Farm farm, User user, FarmRole role) {
        FarmMembership membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(user);
        membership.setFarmRole(role);
        return memberships.saveAndFlush(membership);
    }

    private String bearer(User user) { return "Bearer " + jwt.generateToken(user); }

    private String newWorker(String username, String email) {
        return json.writeValueAsString(Map.of("username", username, "email", email,
                "displayName", "New worker"));
    }

    private String invitationToken(String email) {
        byte[] payload = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o
                JOIN farm_worker_invitations i ON i.email_key=o.idempotency_key
                JOIN users u ON u.id=i.user_id
                WHERE u.email=? AND i.status='PENDING'
                """, byte[].class, email);
        String url = emailCipher.decrypt(payload).get("actionUrl");
        return url.substring(url.indexOf("#token=") + 7);
    }

    private void acceptInvitation(String email, String password) throws Exception {
        mvc.perform(post("/auth/worker-invitations/accept").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", invitationToken(email),
                                "password", password))))
                .andExpect(status().isOk());
    }

    @Test void ownerCreatesWorkerWithoutIssuingCredentialsAndCanReadOnlyOwnFarmWorkers() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        String email = username + "@example.test";
        String path = "/farms/" + farm.getId() + "/workers";

        String body = mvc.perform(post(path).header("Authorization", bearer(owner))
                        .header("X-Farm-Id", farm.getId()).contentType(APPLICATION_JSON)
                        .content(newWorker(username, email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.role").value("FIELD_WORKER"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        UUID membershipId = UUID.fromString(json.readTree(body).path("data").path("id").asString());
        em.flush();
        em.clear();
        assertThat(users.findByEmail(email)).isPresent();
        assertThat(memberships.findById(membershipId).orElseThrow().getFarmRole()).isEqualTo(FarmRole.FIELD_WORKER);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=(select id from users where email=?)",
                Integer.class, email)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='FARM_MEMBERSHIP' and source_id=? and action='CREATE'",
                Integer.class, farm.getId(), membershipId)).isEqualTo(1);
        mvc.perform(get(path).header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(membershipId.toString()));
        mvc.perform(get(path + "/" + membershipId).header("Authorization", bearer(owner))
                        .header("X-Farm-Id", farm.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.username").value(username));
        assertThat(users.findByEmail(email).orElseThrow().isEnabled()).isFalse();
        assertThat(users.findByEmail(email).orElseThrow().isEmailVerified()).isFalse();
        mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", email, "password", "InitialPass123!"))))
                .andExpect(status().isUnauthorized());
    }

    @Test void newlyCreatedWorkerAcceptsInvitationBeforeUsingFarmApis() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        String email = username + "@example.test";
        mvc.perform(post("/farms/{farmId}/workers", farm.getId())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content(newWorker(username, email)))
                .andExpect(status().isCreated());
        mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", username,
                                "password", "InitialPass123!"))))
                .andExpect(status().isUnauthorized());
        String invitation = invitationToken(email);
        acceptInvitation(email, "NewPrivatePass123!");
        mvc.perform(post("/auth/worker-invitations/accept").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", invitation,
                                "password", "OtherPrivatePass123!"))))
                .andExpect(status().isBadRequest());
        String login = mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", username,
                                "password", "NewPrivatePass123!"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.mustChangePassword").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + json.readTree(login).path("data").path("token").asString();
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", bearer))
                .andExpect(status().isOk());
    }

    @Test void pendingWorkerCannotObtainRefreshOrPasskeySession() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        mvc.perform(post("/farms/{farmId}/workers", farm.getId())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON)
                        .content(newWorker(username, username + "@example.test")))
                .andExpect(status().isCreated());
        mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", username,
                                "password", "InitialPass123!"))))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=?", Integer.class,
                users.findByUsername(username).orElseThrow().getId())).isZero();
        mvc.perform(post("/auth/passkey/register-options")).andExpect(status().isUnauthorized());
    }

    @Test void pendingWorkerCannotResetPasswordBeforeAcceptingInvitation() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        String email = username + "@example.test";
        mvc.perform(post("/farms/{farmId}/workers", farm.getId())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content(newWorker(username, email)))
                .andExpect(status().isCreated());
        UUID userId = users.findByEmail(email).orElseThrow().getId();
        String resetToken = UUID.randomUUID().toString();
        resetTokens.saveResetToken(resetToken, userId, users.findById(userId).orElseThrow().getPassword(), 15);

        mvc.perform(post("/auth/reset-password").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("resetToken", resetToken,
                                "newPassword", "InitialPass123!"))))
                .andExpect(status().isBadRequest());
        acceptInvitation(email, "InitialPass123!");
        // Invitation acceptance changes the credential: a previously seeded reset capability is stale.
        mvc.perform(post("/auth/reset-password").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("resetToken", resetToken,
                                "newPassword", "ResetPrivatePass123!"))))
                .andExpect(status().isBadRequest());
        em.clear();
        resetTokens.saveResetToken(resetToken, userId, users.findById(userId).orElseThrow().getPassword(), 15);
        mvc.perform(post("/auth/reset-password").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("resetToken", resetToken,
                                "newPassword", "ResetPrivatePass123!"))))
                .andExpect(status().isOk());
        String login = mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", username,
                                "password", "ResetPrivatePass123!"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.mustChangePassword").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String token = "Bearer " + json.readTree(login).path("data").path("token").asString();
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", token))
                .andExpect(status().isOk());
    }

    @Test void ownerResendRevokesOldInvitationAndForeignOwnerCannotResend() throws Exception {
        User owner = account(null);
        User foreign = account(null);
        Farm farm = farm(owner);
        farm(foreign);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        String email = username + "@example.test";
        String response = mvc.perform(post("/farms/{farmId}/workers", farm.getId())
                        .with(isolatedLoginClient())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content(newWorker(username, email)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID membershipId = UUID.fromString(json.readTree(response).path("data").path("id").asString());
        String oldToken = invitationToken(email);
        String oldKey = jdbc.queryForObject("""
                SELECT email_key FROM farm_worker_invitations WHERE membership_id=? AND status='PENDING'
                """, String.class, membershipId);
        mvc.perform(post("/farms/{farmId}/workers/{membershipId}/invitation", farm.getId(), membershipId)
                        .with(isolatedLoginClient())
                        .header("Authorization", bearer(foreign)).header("X-Farm-Id", farm.getId()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/farms/{farmId}/workers/{membershipId}/invitation", farm.getId(), membershipId)
                        .with(isolatedLoginClient())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE idempotency_key=?",
                String.class, oldKey)).isEqualTo("CANCELED");
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                byte[].class, oldKey)).isNull();
        mvc.perform(post("/auth/worker-invitations/accept").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", oldToken,
                                "password", "NewPrivatePass123!"))))
                .andExpect(status().isBadRequest());
        acceptInvitation(email, "NewPrivatePass123!");
        mvc.perform(post("/farms/{farmId}/workers/{membershipId}/invitation", farm.getId(), membershipId)
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId()))
                .andExpect(status().isConflict());
    }

    @Test void expiredInvitationCannotActivateWorkerAndClearsQueuedSecret() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        String username = "new_" + UUID.randomUUID().toString().replace("-", "");
        String email = username + "@example.test";
        mvc.perform(post("/farms/{farmId}/workers", farm.getId())
                        .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content(newWorker(username, email)))
                .andExpect(status().isCreated());
        String token = invitationToken(email);
        String key = jdbc.queryForObject("""
                SELECT email_key FROM farm_worker_invitations i JOIN users u ON u.id=i.user_id
                WHERE u.email=? AND i.status='PENDING'
                """, String.class, email);
        jdbc.update("UPDATE farm_worker_invitations SET token_expires_at=now()-interval '1 second' WHERE email_key=?",
                key);
        mvc.perform(post("/auth/worker-invitations/accept").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token,
                                "password", "NewPrivatePass123!"))))
                .andExpect(status().isBadRequest());
        invitations.cleanupExpired();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_worker_invitations WHERE email_key=?",
                String.class, key)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT secret_payload FROM email_outbox WHERE idempotency_key=?",
                byte[].class, key)).isNull();
        assertThat(users.findByEmail(email).orElseThrow().isEnabled()).isFalse();
    }

    @Test void workerAdminAndForeignOwnerCannotManageWorkers() throws Exception {
        User owner = account(null);
        User foreignOwner = account(null);
        User worker = account(null);
        User admin = account(PlatformRole.SUPER_ADMIN);
        Farm farm = farm(owner);
        farm(foreignOwner);
        membership(farm, worker, FarmRole.FIELD_WORKER);
        String path = "/farms/" + farm.getId() + "/workers";
        String payload = newWorker("new_" + UUID.randomUUID().toString().replace("-", ""),
                "test_" + UUID.randomUUID() + "@example.test");
        for (User forbidden : new User[]{worker, admin, foreignOwner}) {
            mvc.perform(get(path).header("Authorization", bearer(forbidden))
                            .header("X-Farm-Id", farm.getId())).andExpect(status().isForbidden());
            mvc.perform(post(path).header("Authorization", bearer(forbidden))
                            .header("X-Farm-Id", farm.getId()).contentType(APPLICATION_JSON).content(payload)
                            .with(request -> { request.setRemoteAddr("workers_forbidden_" + farm.getId()); return request; }))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(path).header("Authorization", bearer(owner))
                        .header("X-Farm-Id", UUID.randomUUID()).contentType(APPLICATION_JSON).content(payload)
                        .with(request -> { request.setRemoteAddr("workers_forbidden_" + farm.getId()); return request; }))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from farm_memberships where farm_id=? and farm_role='FIELD_WORKER'",
                Integer.class, farm.getId())).isEqualTo(1);
    }

    @Test void duplicateExistingAccountIsNotSilentlyAttachedToFarm() throws Exception {
        User owner = account(null);
        User existing = account(null);
        Farm farm = farm(owner);
        mvc.perform(post("/farms/{farmId}/workers", farm.getId()).header("Authorization", bearer(owner))
                        .header("X-Farm-Id", farm.getId()).contentType(APPLICATION_JSON)
                        .content(newWorker("another_" + UUID.randomUUID().toString().replace("-", ""), existing.getEmail())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));
        assertThat(memberships.findByFarmIdAndUserId(farm.getId(), existing.getId())).isEmpty();
    }

    @Test void usernameCannotImpersonateAnEmailLoginIdentifier() throws Exception {
        User owner = account(null);
        Farm farm = farm(owner);
        mvc.perform(post("/farms/{farmId}/workers", farm.getId()).header("Authorization", bearer(owner))
                        .header("X-Farm-Id", farm.getId()).contentType(APPLICATION_JSON)
                        .content(newWorker("fake@example.test", "other_" + UUID.randomUUID() + "@example.test")))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from farm_memberships where farm_id=? and farm_role='FIELD_WORKER'",
                Integer.class, farm.getId())).isZero();
    }

    @Test void disabledWorkerLosesFarmAccessAndStaleStatusCommandCannotRestoreIt() throws Exception {
        User owner = account(null);
        User worker = account(null);
        worker.setPassword(passwords.encode("FixturePrivatePass123!"));
        users.saveAndFlush(worker);
        Farm farm = farm(owner);
        FarmMembership membership = membership(farm, worker, FarmRole.FIELD_WORKER);
        String path = "/farms/" + farm.getId() + "/workers/" + membership.getId() + "/status";
        String workerToken = bearer(worker);
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", workerToken))
                .andExpect(status().isOk());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content("{\"active\":false,\"expectedVersion\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("DISABLED"))
                .andExpect(jsonPath("$.data.version").value(1));
        em.flush();
        em.clear();
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", workerToken))
                .andExpect(status().isForbidden());
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content("{\"active\":true,\"expectedVersion\":0}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",
                Long.class, membership.getId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='FARM_MEMBERSHIP' and source_id=? and action='DISABLE'",
                Integer.class, farm.getId(), membership.getId())).isEqualTo(1);
        mvc.perform(patch(path).header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                        .contentType(APPLICATION_JSON).content("{\"active\":true,\"expectedVersion\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
        em.flush();
        em.clear();
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", workerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FARM_REAUTHENTICATION_REQUIRED"));
        mvc.perform(get("/auth/me").header("Authorization", workerToken)).andExpect(status().isOk());
        String login = mvc.perform(post("/auth/login").with(isolatedLoginClient()).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", worker.getUsername(),
                                "password", "FixturePrivatePass123!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String fresh = json.readTree(login).at("/data/token").asString();
        mvc.perform(get("/farms/{farmId}", farm.getId()).header("Authorization", "Bearer " + fresh))
                .andExpect(status().isOk());
    }

    @Test void ownerMembershipCannotBeChangedThroughWorkerRouteAndForeignMembershipIsHidden() throws Exception {
        User owner = account(null);
        User foreignOwner = account(null);
        Farm farm = farm(owner);
        Farm foreignFarm = farm(foreignOwner);
        FarmMembership ownerMembership = memberships.findByFarmIdAndUserId(farm.getId(), owner.getId()).orElseThrow();
        FarmMembership foreignWorker = membership(foreignFarm, account(null), FarmRole.FIELD_WORKER);
        for (UUID target : new UUID[]{ownerMembership.getId(), foreignWorker.getId()}) {
            mvc.perform(get("/farms/{farmId}/workers/{membershipId}", farm.getId(), target)
                            .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId()))
                    .andExpect(status().isNotFound());
            mvc.perform(patch("/farms/{farmId}/workers/{membershipId}/status", farm.getId(), target)
                            .header("Authorization", bearer(owner)).header("X-Farm-Id", farm.getId())
                            .contentType(APPLICATION_JSON).content("{\"active\":false,\"expectedVersion\":0}"))
                    .andExpect(status().isNotFound());
        }
        assertThat(memberships.findById(ownerMembership.getId()).orElseThrow().getStatus())
                .isEqualTo(FarmMembership.Status.ACTIVE);
        assertThat(memberships.findById(foreignWorker.getId()).orElseThrow().getStatus())
                .isEqualTo(FarmMembership.Status.ACTIVE);
    }
}
