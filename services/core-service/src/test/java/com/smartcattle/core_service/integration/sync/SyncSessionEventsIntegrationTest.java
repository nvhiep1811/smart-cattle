package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.util.HashMap;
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
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies real-time SSE session revocation push via GET /sync/session-events + Redis Pub/Sub
 * when an owner signs a worker out, plus 403 rejection on revoked tokens and foreign farms.
 */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SyncSessionEventsIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmWorkerInvitationService invitations;

    private record WorkerFixture(Actor owner, UUID membership, String bearer) { }

    private WorkerFixture activatedWorker() throws Exception {
        Actor owner = owner();
        String username = "sseworker_" + UUID.randomUUID().toString().replace("-", "");
        var create = new HashMap<String, Object>();
        create.put("username", username);
        create.put("activation", "CODE");
        JsonNode created = json.readTree(mvc.perform(post("/farms/{farm}/workers", owner.farm())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(json.writeValueAsString(create)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        invitations.acceptCode(created.at("/activationCode/code").asString(), "WorkerSse123!");
        UUID membership = UUID.fromString(created.path("id").asString());

        JsonNode login = json.readTree(mvc.perform(post("/auth/login")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "usernameOrEmail", username,
                                "password", "WorkerSse123!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        return new WorkerFixture(owner, membership, "Bearer " + login.path("token").asString());
    }

    @Test
    void ownerSignOutImmediatelyPushesSessionRevokedEventAndBlocksReconnect() throws Exception {
        WorkerFixture fx = activatedWorker();
        Actor foreignOwner = owner();

        // Foreign farm is rejected with 403 FORBIDDEN (BOLA)
        mvc.perform(get("/sync/session-events")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", fx.bearer())
                        .header("X-Farm-Id", foreignOwner.farm()))
                .andExpect(status().isForbidden());

        // Active worker opens SSE stream
        MvcResult stream = mvc.perform(get("/sync/session-events")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", fx.bearer())
                        .header("X-Farm-Id", fx.owner().farm()))
                .andExpect(request().asyncStarted())
                .andReturn();

        // Owner signs worker out remotely -> commits DB + publishes AFTER_COMMIT -> Redis Pub/Sub -> SSE push
        mvc.perform(post("/farms/{farm}/workers/{member}/sign-out", fx.owner().farm(), fx.membership())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", fx.owner().bearer())
                        .header("X-Farm-Id", fx.owner().farm()))
                .andExpect(status().isOk());

        // Wait for async SSE completion and assert event:session_revoked payload
        stream.getAsyncResult(5000);
        String body = mvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("event:session_revoked");
        assertThat(body).contains(fx.owner().farm().toString());

        // Reconnecting with the revoked token immediately fails with 403 FARM_REAUTHENTICATION_REQUIRED
        mvc.perform(get("/sync/session-events")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", fx.bearer())
                        .header("X-Farm-Id", fx.owner().farm()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FARM_REAUTHENTICATION_REQUIRED"));
    }
}
