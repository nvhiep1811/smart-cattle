package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.domain.sync.retention.SyncRetentionService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies end-to-end sync activity recording on POST /sync/ack, 15-minute APP_OPEN coalescing,
 * owner-only BOLA enforcement on GET /farms/{farmId}/workers/{membershipId}/sync-history, and
 * 30-day retention cleanup via SyncRetentionService.
 */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkerSyncHistoryIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired SyncRetentionService retention;

    private record WorkerFixture(Actor owner, UUID membership, UUID userId, String bearer, UUID deviceId, String cursor) { }

    private WorkerFixture activatedWorkerWithCursor() throws Exception {
        Actor owner = owner();
        String username = "synchist_" + UUID.randomUUID().toString().replace("-", "");
        var create = new HashMap<String, Object>();
        create.put("username", username);
        create.put("activation", "CODE");
        JsonNode created = json.readTree(mvc.perform(post("/farms/{farm}/workers", owner.farm())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(json.writeValueAsString(create)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        invitations.acceptCode(created.at("/activationCode/code").asString(), "WorkerSync123!");
        UUID membership = UUID.fromString(created.path("id").asString());
        UUID userId = UUID.fromString(created.path("userId").asString());

        JsonNode login = json.readTree(mvc.perform(post("/auth/login")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "usernameOrEmail", username,
                                "password", "WorkerSync123!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        String workerBearer = "Bearer " + login.path("token").asString();

        JsonNode dev = json.readTree(mvc.perform(post("/sync/devices")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", workerBearer).header("X-Farm-Id", owner.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "installationId", UUID.randomUUID().toString(),
                                "platform", "ANDROID",
                                "appVersion", "1.0.0"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        UUID deviceId = UUID.fromString(dev.path("id").asString());

        JsonNode boot = json.readTree(mvc.perform(post("/sync/bootstrap")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", workerBearer).header("X-Farm-Id", owner.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("deviceId", deviceId.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        String snapCursor = boot.path("snapshotCursor").asString();
        String changesCursor = null;
        while (snapCursor != null && !snapCursor.isBlank()) {
            JsonNode page = json.readTree(mvc.perform(get("/sync/bootstrap")
                            .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                            .header("Authorization", workerBearer).header("X-Farm-Id", owner.farm())
                            .param("deviceId", deviceId.toString())
                            .param("cursor", snapCursor)
                            .param("limit", "200"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
            if (page.path("hasMore").asBoolean()) {
                snapCursor = page.path("nextPageCursor").asString();
            } else {
                changesCursor = page.path("changesCursor").asString();
                snapCursor = null;
            }
        }
        assertThat(changesCursor).isNotBlank();
        return new WorkerFixture(owner, membership, userId, workerBearer, deviceId, changesCursor);
    }

    private void sendAck(WorkerFixture w, Map<String, Object> body) throws Exception {
        mvc.perform(post("/sync/ack")
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", w.bearer()).header("X-Farm-Id", w.owner().farm())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    @Test void recordsEventsCoalescesAppOpenEnforcesBolaAndPurgesAfter30Days() throws Exception {
        WorkerFixture w = activatedWorkerWithCursor();

        // 1. INITIAL_SYNC
        sendAck(w, Map.of("deviceId", w.deviceId(), "cursor", w.cursor(), "trigger", "INITIAL_SYNC"));
        // 2. Legacy 2-field ACK (no trigger) -> defaults to APP_OPEN
        sendAck(w, Map.of("deviceId", w.deviceId(), "cursor", w.cursor()));
        // 3. Duplicate APP_OPEN within 15 minutes -> coalesced (not duplicated)
        sendAck(w, Map.of("deviceId", w.deviceId(), "cursor", w.cursor(), "trigger", "APP_OPEN"));
        // 4. OUTBOX_FLUSH with itemsSent = 3
        sendAck(w, Map.of("deviceId", w.deviceId(), "cursor", w.cursor(), "trigger", "OUTBOX_FLUSH", "itemsSent", 3));
        // 5. MANUAL_REFRESH
        sendAck(w, Map.of("deviceId", w.deviceId(), "cursor", w.cursor(), "trigger", "MANUAL_REFRESH"));

        // Owner reads history
        JsonNode history = json.readTree(mvc.perform(
                        get("/farms/{farm}/workers/{member}/sync-history", w.owner().farm(), w.membership())
                                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                                .header("Authorization", w.owner().bearer())
                                .header("X-Farm-Id", w.owner().farm())
                                .param("limit", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastSyncAt").isNotEmpty())
                .andExpect(jsonPath("$.data.devices[0].platform").value("ANDROID"))
                .andReturn().getResponse().getContentAsString()).path("data");

        JsonNode events = history.path("events");
        // Expect 4 events (MANUAL_REFRESH, OUTBOX_FLUSH, APP_OPEN coalesced once, INITIAL_SYNC)
        assertThat(events).hasSize(4);
        assertThat(events.get(0).path("eventKind").asString()).isEqualTo("MANUAL_REFRESH");
        assertThat(events.get(1).path("eventKind").asString()).isEqualTo("OUTBOX_FLUSH");
        assertThat(events.get(1).path("itemsSent").asInt()).isEqualTo(3);
        assertThat(events.get(2).path("eventKind").asString()).isEqualTo("APP_OPEN");
        assertThat(events.get(3).path("eventKind").asString()).isEqualTo("INITIAL_SYNC");

        // Field worker cannot read owner history endpoint
        mvc.perform(get("/farms/{farm}/workers/{member}/sync-history", w.owner().farm(), w.membership())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", w.bearer())
                        .header("X-Farm-Id", w.owner().farm()))
                .andExpect(status().isForbidden());

        // Cross-farm owner BOLA check
        Actor otherOwner = owner();
        mvc.perform(get("/farms/{farm}/workers/{member}/sync-history", w.owner().farm(), w.membership())
                        .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                        .header("Authorization", otherOwner.bearer())
                        .header("X-Farm-Id", w.owner().farm()))
                .andExpect(status().isForbidden());

        // Retention purges events older than 30 days while keeping recent ones
        UUID oldId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sync_device_events
                  (id, farm_id, farm_membership_id, device_id, event_kind, platform, app_version, items_sent, occurred_at)
                VALUES (?,?,?,?,'APP_OPEN','ANDROID','1.0.0',0,?)
                """, oldId, w.owner().farm(), w.membership(), w.deviceId(),
                Timestamp.from(Instant.now().minus(31, ChronoUnit.DAYS)));

        retention.cleanFarm(w.owner().farm());

        Integer remainingOld = jdbc.queryForObject(
                "SELECT count(*) FROM sync_device_events WHERE id=?", Integer.class, oldId);
        Integer remainingRecent = jdbc.queryForObject(
                "SELECT count(*) FROM sync_device_events WHERE farm_membership_id=?", Integer.class, w.membership());
        assertThat(remainingOld).isZero();
        assertThat(remainingRecent).isEqualTo(4);
    }
}
