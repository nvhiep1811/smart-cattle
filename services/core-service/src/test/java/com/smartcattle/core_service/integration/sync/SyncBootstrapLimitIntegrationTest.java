package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader.Projection;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.sync.bootstrap.max-items=2", "app.sync.bootstrap.max-bytes=400"})
@AutoConfigureMockMvc
class SyncBootstrapLimitIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @MockitoSpyBean SyncSnapshotProjectionReader projectionReader;
    private User user;
    private UUID farm;
    private UUID device;
    private String bearer;

    @BeforeEach void setup() {
        String name = "bootstrap_limit_" + UUID.randomUUID().toString().replace("-", "");
        user = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        bearer = "Bearer " + tokens.generateToken(user);
        farm = UUID.randomUUID(); device = UUID.randomUUID(); UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, name);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", membership, farm, user.getId());
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                device, user.getId(), membership, UUID.randomUUID());
    }

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM sync_devices WHERE id=?", device);
        jdbc.update("DELETE FROM barns WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        users.deleteById(user.getId());
    }

    private ResultActions start() throws Exception {
        return mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))));
    }

    @Test void itemLimitFailureRollsBackReplacementAndKeepsPreviousCompleteSnapshot() throws Exception {
        String old = json.readTree(start().andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("snapshotCursor").asText();
        for (int i = 0; i < 3; i++) jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')", UUID.randomUUID(), farm, "Barn " + i);
        start().andExpect(status().is(413)).andExpect(jsonPath("$.code").value("SYNC_SNAPSHOT_TOO_LARGE"));
        mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", old))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE device_id=?", Integer.class, device)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?", Integer.class, farm)).isEqualTo(3);
    }

    @Test void byteLimitFailureLeavesNoPartialSnapshotAndDoesNotDeleteSource() throws Exception {
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status,description) VALUES (?,?,'Large',10,'ACTIVE',?)", UUID.randomUUID(), farm, "x".repeat(1000));
        start().andExpect(status().is(413)).andExpect(jsonPath("$.code").value("SYNC_SNAPSHOT_TOO_LARGE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE device_id=?", Integer.class, device)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void laterProjectionLimitRollsBackInsertedItemsAndRestoresNonemptySnapshot() throws Exception {
        UUID barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Original',10,'ACTIVE')", barn, farm);
        String oldToken = json.readTree(start().andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("snapshotCursor").asText();
        UUID oldSnapshot = jdbc.queryForObject("SELECT id FROM sync_snapshots WHERE device_id=?", UUID.class, device);
        var oldItems = jdbc.queryForList("SELECT ordinal,entity_id,payload::text FROM sync_snapshot_items WHERE snapshot_id=? ORDER BY ordinal", oldSnapshot);
        assertThat(oldItems).hasSize(1);
        List<UUID> batches = List.of(UUID.randomUUID(), UUID.randomUUID());
        var observedPartialInsert = new AtomicBoolean();
        try {
            for (UUID batch : batches) jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) VALUES (?,?,?,'2026-01-01','ACTIVE')", batch, farm, "Limit " + batch);
            jdbc.update("UPDATE barns SET name='Changed source' WHERE id=?", barn);
            doAnswer(call -> {
                UUID replacement = jdbc.queryForObject("SELECT id FROM sync_snapshots WHERE device_id=?", UUID.class, device);
                assertThat(replacement).isNotEqualTo(oldSnapshot);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, replacement)).isEqualTo(1);
                observedPartialInsert.set(true);
                return call.callRealMethod();
            }).when(AopTestUtils.<SyncSnapshotProjectionReader>getUltimateTargetObject(projectionReader))
                    .count(eq(Projection.PRODUCTION_BATCH), any(Binding.class));
            start().andExpect(status().is(413)).andExpect(jsonPath("$.code").value("SYNC_SNAPSHOT_TOO_LARGE"));
            assertThat(observedPartialInsert).isTrue();
            assertThat(jdbc.queryForList("SELECT id FROM sync_snapshots WHERE device_id=?", UUID.class, device)).containsExactly(oldSnapshot);
            assertThat(jdbc.queryForList("SELECT ordinal,entity_id,payload::text FROM sync_snapshot_items WHERE snapshot_id=? ORDER BY ordinal", oldSnapshot)).isEqualTo(oldItems);
            mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                    .param("deviceId", device.toString()).param("cursor", oldToken))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(1))
                    .andExpect(jsonPath("$.data.items[0].data.name").value("Original"));
            assertThat(jdbc.queryForObject("SELECT name FROM barns WHERE id=?", String.class, barn)).isEqualTo("Changed source");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM production_batches WHERE farm_id=?", Integer.class, farm)).isEqualTo(2);
        } finally {
            for (UUID batch : batches) jdbc.update("DELETE FROM production_batches WHERE id=?", batch);
        }
    }
}
