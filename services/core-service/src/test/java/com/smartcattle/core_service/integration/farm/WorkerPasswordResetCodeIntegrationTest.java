package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An owner hands an activated, single-farm worker a one-time code; the worker sets a new password with it through
 * POST /auth/reset-password. Only the newest code works, it is single-use, old sessions end, and a shared or
 * not-yet-activated account is refused.
 */
@SpringBootTest(properties = {
        "app.activity.enabled=false",
        "app.farm.existing-worker-invitations-enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkerPasswordResetCodeIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired AuthService auth;
    @Autowired PlatformTransactionManager transactions;

    private record Worker(Actor owner, UUID membership, UUID user, String username) { }

    private Worker worker(boolean activate) throws Exception {
        Actor owner = owner();
        String username = "resetcode_" + UUID.randomUUID().toString().replace("-", "");
        var request = new HashMap<String, Object>();
        request.put("username", username);
        request.put("activation", "CODE");
        JsonNode data = json.readTree(mvc.perform(post("/farms/{farm}/workers", owner.farm())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        if (activate) invitations.acceptCode(data.at("/activationCode/code").asString(), "WorkerOldPass123!");
        return new Worker(owner, UUID.fromString(data.path("id").asString()),
                UUID.fromString(data.path("userId").asString()), username);
    }

    private ResultActions issue(Worker worker, String bearer) throws Exception {
        return mvc.perform(post("/farms/{farm}/workers/{member}/password-reset-code", worker.owner().farm(),
                        worker.membership())
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .header("Authorization", bearer).header("X-Farm-Id", worker.owner().farm()));
    }

    private String code(Worker worker) throws Exception {
        return json.readTree(issue(worker, worker.owner().bearer()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString()).at("/data/code").asString();
    }

    private ResultActions reset(String code, String password) throws Exception {
        return mvc.perform(post("/auth/reset-password")
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("resetToken", code, "newPassword", password))));
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/auth/login")
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("usernameOrEmail", username, "password", password))));
    }

    @Test void ownerCodeLetsTheWorkerSetANewPasswordOnceAndOnlyTheNewestCodeWorks() throws Exception {
        Worker worker = worker(true);
        String first = code(worker);
        assertThat(first).matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}");
        String second = code(worker);
        assertThat(second).isNotEqualTo(first);
        String refresh = json.readTree(login(worker.username(), "WorkerOldPass123!").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).at("/data/refreshToken").asString();

        reset(first, "WorkerNewPass456!").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
        // Typed as the owner read it out: lower case, spaces instead of dashes.
        reset(second.toLowerCase().replace("-", " "), "WorkerNewPass456!").andExpect(status().isOk());
        reset(second, "WorkerOtherPass789!").andExpect(status().isBadRequest());

        login(worker.username(), "WorkerOldPass123!").andExpect(status().isUnauthorized());
        login(worker.username(), "WorkerNewPass456!").andExpect(status().isOk());
        // The session from before the reset is over on every device.
        mvc.perform(post("/auth/refresh").with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .contentType("application/json").content(json.writeValueAsString(Map.of("refreshToken", refresh))))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE source_id=? AND action=?",
                Integer.class, worker.membership(), "PASSWORD_RESET_CODE")).isEqualTo(2);
    }

    @Test void logoutInvalidatesAccessAndCodesFromJustThatOwnerSession() throws Exception {
        Worker worker = worker(true);
        var user = users.findById(worker.owner().user()).orElseThrow();
        var first = auth.createAuthResponse(user);
        var second = auth.createAuthResponse(user);
        String bearer = "Bearer " + first.getToken();
        String code = json.readTree(issue(worker, bearer).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).at("/data/code").asString();
        auth.logout(first.getRefreshToken());
        reset(code, "WorkerNewPass456!").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
        issue(worker, bearer).andExpect(status().isUnauthorized());
        issue(worker, "Bearer " + second.getToken()).andExpect(status().isOk());
    }

    @Test void codeCannotChangeCredentialsAfterTheWorkerJoinsAnotherFarm() throws Exception {
        Worker worker = worker(true);
        String code = code(worker);
        actor(worker.user(), owner().farm(), "FIELD_WORKER");
        reset(code, "WorkerNewPass456!").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
    }

    @Test void logoutCommittedWhileWaitingForTheOwnerLockStopsCodeIssuance() throws Exception {
        Worker worker = worker(true);
        var session = auth.createAuthResponse(users.findById(worker.owner().user()).orElseThrow());
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<Integer> pending = new TransactionTemplate(transactions).execute(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                auth.logout(session.getRefreshToken());
                Future<Integer> result = executor.submit(() -> issue(worker, "Bearer " + session.getToken())
                        .andReturn().getResponse().getStatus());
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!result.isDone() && System.nanoTime() < deadline) {
                    if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))
                            """, Boolean.class, blocker))) return result;
                    try { Thread.sleep(20); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }
                throw new AssertionError("Issue must wait for logout's owner lock");
            });
            assertThat(pending.get(15, TimeUnit.SECONDS)).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE source_id=? AND action=?",
                Integer.class, worker.membership(), "PASSWORD_RESET_CODE")).isZero();
    }

    @Test void changingTheIssuersMembershipInvalidatesHandedOutCodes() throws Exception {
        Worker worker = worker(true);
        String code = code(worker);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED', version=version+1 WHERE id=?",
                worker.owner().membership());
        reset(code, "WorkerNewPass456!").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
    }

    @Test void refusesNotActivatedSharedAccountsAndAnyoneButTheOwner() throws Exception {
        Worker pending = worker(false);
        issue(pending, pending.owner().bearer()).andExpect(status().isConflict());

        Worker shared = worker(true);
        Actor otherOwner = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), otherOwner.farm(), shared.user());
        issue(shared, shared.owner().bearer()).andExpect(status().isConflict());

        Worker single = worker(true);
        String workerBearer = "Bearer " + jwt.generateToken(users.findById(single.user()).orElseThrow());
        issue(single, workerBearer).andExpect(status().isForbidden());
        Actor stranger = owner();
        issue(single, stranger.bearer()).andExpect(status().isForbidden());
    }
}
