package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.sync.retention.SyncRetentionService;
import com.smartcattle.core_service.domain.sync.retention.SyncRetentionRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** Committed fixtures: cleanup must own and commit an independent transaction. */
@SpringBootTest
@AutoConfigureMockMvc
class SyncRetentionIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SyncRetentionService retention;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @MockitoSpyBean SyncRetentionRepository repository;
    private User user;
    private UUID farm, membership, device;

    @BeforeEach void setup() {
        String name = "retention_" + UUID.randomUUID().toString().replace("-", "");
        user = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        farm = UUID.randomUUID(); membership = UUID.randomUUID(); device = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, name);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", membership, farm, user.getId());
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                device, user.getId(), membership, UUID.randomUUID());
    }

    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM sync_devices WHERE farm_membership_id=?", membership);
            for (String table : List.of("sync_change_logs", "sync_farm_counters", "farm_memberships")) {
                jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farm);
            }
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            users.deleteById(user.getId());
        });
    }

    private void oldLogs(int count) {
        jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence) VALUES (?,?)", farm, count);
        jdbc.update("""
                INSERT INTO sync_change_logs(farm_id,sequence,entity_type,entity_id,operation,payload,changed_at)
                SELECT ?,n,'BARN',?,'UPSERT','{}'::jsonb,clock_timestamp()-interval '31 days'
                FROM generate_series(1,?) n
                """, farm, UUID.randomUUID(), count);
    }

    private long floor() {
        return jdbc.queryForObject("SELECT retention_floor FROM sync_farm_counters WHERE farm_id=?", Long.class, farm);
    }

    private List<Long> sequences() {
        return jdbc.queryForList("SELECT sequence FROM sync_change_logs WHERE farm_id=? ORDER BY sequence", Long.class, farm);
    }

    private UUID snapshot(long watermark, boolean expired) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sync_snapshots(id,device_id,farm_id,user_id,membership_id,farm_role,
                    scope_version,protocol_version,watermark,created_at,expires_at)
                VALUES (?,?,?,?,?,'FARM_OWNER',0,1,?,clock_timestamp()-interval '2 hours',
                    clock_timestamp() + (? * interval '1 hour'))
                """, id, device, farm, user.getId(), membership, watermark, expired ? -1 : 1);
        jdbc.update("INSERT INTO sync_snapshot_items(snapshot_id,ordinal,entity_type,entity_id,payload) VALUES (?,1,'BARN',?,'{}')", id, UUID.randomUUID());
        jdbc.update("INSERT INTO sync_snapshot_cursors(token_hash,snapshot_id,after_ordinal) VALUES (?, ?,0)", hash(), id);
        return id;
    }

    private String hash() { return UUID.randomUUID().toString().replace("-", "").repeat(2); }

    private void cursor(String hash, boolean expired) {
        jdbc.update("""
                INSERT INTO sync_cursors(token_hash,device_id,farm_id,user_id,membership_id,farm_role,
                    scope_version,protocol_version,sequence,created_at,expires_at)
                VALUES (?,?,?,?,?,'FARM_OWNER',0,1,0,clock_timestamp()-interval '40 days',
                    clock_timestamp() + (? * interval '1 day'))
                """, hash, device, farm, user.getId(), membership, expired ? -1 : 1);
    }

    @Test void deletesExpiredPrefixAndAtomicallyAdvancesFloorWithoutChangingWatermarkOrAck() {
        oldLogs(3);
        jdbc.update("UPDATE sync_change_logs SET changed_at=clock_timestamp() WHERE farm_id=? AND sequence=3", farm);
        var result = retention.cleanFarm(farm);
        assertThat(result.acquired()).isTrue();
        assertThat(result.logsDeleted()).isEqualTo(2);
        assertThat(sequences()).containsExactly(3L);
        assertThat(floor()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM sync_farm_counters WHERE farm_id=?", Long.class, farm)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
        assertThat(retention.cleanFarm(farm).logsDeleted()).isZero();
    }

    @Test void freshEarlierRowStopsCleanupDespiteLaterExpiredTimestamp() {
        oldLogs(3);
        jdbc.update("UPDATE sync_change_logs SET changed_at=clock_timestamp() WHERE farm_id=? AND sequence=2", farm);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(1);
        assertThat(floor()).isEqualTo(1);
        assertThat(sequences()).containsExactly(2L, 3L);
    }

    @Test void missingSequenceDoesNotBecomeSilentDataLoss() {
        oldLogs(3);
        jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=? AND sequence=2", farm);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(1);
        assertThat(floor()).isEqualTo(1);
        assertThat(sequences()).containsExactly(3L);
    }

    @Test void liveSnapshotKeepsAllChangesAfterItsWatermark() {
        oldLogs(4); snapshot(2, false);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(2);
        assertThat(floor()).isEqualTo(2);
        assertThat(sequences()).containsExactly(3L, 4L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void expiredSnapshotReleasesWatermarkAndCascadesOnlyItsPagesAndItems() {
        oldLogs(4); UUID expired = snapshot(0, true);
        var result = retention.cleanFarm(farm);
        assertThat(result.snapshotsDeleted()).isEqualTo(1);
        assertThat(result.logsDeleted()).isEqualTo(4);
        assertThat(floor()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, expired)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_cursors WHERE snapshot_id=?", Integer.class, expired)).isZero();
    }

    @Test void deletesOnlyExpiredCursorsEvenWithoutACounter() {
        String expired = hash(), active = hash(); cursor(expired, true); cursor(active, false);
        var result = retention.cleanFarm(farm);
        assertThat(result.cursorsDeleted()).isEqualTo(1);
        assertThat(result.logsDeleted()).isZero();
        assertThat(jdbc.queryForList("SELECT token_hash FROM sync_cursors WHERE farm_id=?", String.class, farm)).containsExactly(active);
    }

    @Test void boundedLogBatchesMakeMonotonicProgress() {
        oldLogs(1003);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(1000);
        assertThat(floor()).isEqualTo(1000);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(3);
        assertThat(floor()).isEqualTo(1003);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isZero();
    }

    @Test void boundedCursorBatchKeepsRemainingExpiredRowsForNextTick() {
        jdbc.update("""
                INSERT INTO sync_cursors(token_hash,device_id,farm_id,user_id,membership_id,farm_role,
                    scope_version,protocol_version,sequence,created_at,expires_at)
                SELECT md5(? || n::text)||md5(n::text || ?),?,?,?,?,'FARM_OWNER',0,1,0,
                    clock_timestamp()-interval '40 days',clock_timestamp()-interval '1 day'
                FROM generate_series(1,1002) n
                """, farm.toString(), farm.toString(), device, farm, user.getId(), membership);
        assertThat(retention.cleanFarm(farm).cursorsDeleted()).isEqualTo(1000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE farm_id=?", Integer.class, farm)).isEqualTo(2);
        assertThat(retention.cleanFarm(farm).cursorsDeleted()).isEqualTo(2);
    }

    @Test void inactiveFarmIsStillEligibleForInternalMaintenance() {
        oldLogs(1);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(1);
    }

    @Test void anotherFarmOrMissingFarmNeverDeletesThisFarmsRows() {
        oldLogs(2); UUID other = UUID.randomUUID();
        assertThat(retention.cleanFarm(other).acquired()).isFalse();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Retention other farm')", other);
        try {
            assertThat(retention.cleanFarm(other).acquired()).isTrue();
            assertThat(sequences()).containsExactly(1L, 2L);
            assertThat(floor()).isZero();
        } finally { jdbc.update("DELETE FROM farms WHERE id=?", other); }
    }

    @Test void skipsBusyFarmInsteadOfDeletingBehindReaderOrWriterLock() throws Exception {
        oldLogs(2);
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var holder = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                locked.countDown();
                try { assertThat(release.await(15, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(retention.cleanFarm(farm).acquired()).isFalse();
            assertThat(sequences()).containsExactly(1L, 2L);
            assertThat(floor()).isZero();
            release.countDown(); holder.get(10, TimeUnit.SECONDS);
            assertThat(retention.cleanFarm(farm).logsDeleted()).isEqualTo(2);
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void failureAfterFloorWriteRollsBackLogsCursorsAndSnapshotTogether() {
        oldLogs(2); UUID expiredSnapshot = snapshot(0, true);
        String expiredCursor = hash(); cursor(expiredCursor, true);
        SyncRetentionRepository target = AopTestUtils.getUltimateTargetObject(repository);
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("Injected failure after floor update");
        }).when(target).purgePrefix(eq(farm), eq(0L), eq(2L));
        try {
            assertThatThrownBy(() -> retention.cleanFarm(farm)).hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("Injected failure after floor update");
            assertThat(sequences()).containsExactly(1L, 2L);
            assertThat(floor()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE token_hash=?", Integer.class, expiredCursor)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, expiredSnapshot)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_cursors WHERE snapshot_id=?", Integer.class, expiredSnapshot)).isEqualTo(1);
        } finally { reset(target); }
    }

    @Test void atMostOneExpiredSnapshotIsCascadedPerFarmTick() {
        snapshot(0, true);
        UUID originalDevice = device;
        device = UUID.randomUUID();
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                device, user.getId(), membership, UUID.randomUUID());
        snapshot(0, true); device = originalDevice;
        assertThat(retention.cleanFarm(farm).snapshotsDeleted()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        assertThat(retention.cleanFarm(farm).snapshotsDeleted()).isEqualTo(1);
    }

    @Test
    @EnabledIfSystemProperty(named = "sync.retention.benchmark", matches = "true")
    void expiredSnapshotAtItemCapIsCascadedWithinRetentionTimeout() {
        UUID expired = snapshot(0, true);
        jdbc.update("""
                INSERT INTO sync_snapshot_items(snapshot_id,ordinal,entity_type,entity_id,payload)
                SELECT ?,n,'BARN',md5(? || n::text)::uuid,'{"name":"benchmark"}'::jsonb
                FROM generate_series(2,100000) n
                """, expired, expired.toString());
        jdbc.update("UPDATE sync_snapshots SET item_count=100000 WHERE id=?", expired);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, expired))
                .isEqualTo(100000);

        long started = System.nanoTime();
        var result = retention.cleanFarm(farm);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        System.out.printf("SYNC_RETENTION_100K_ITEMS elapsedMs=%d%n", elapsed.toMillis());
        assertThat(result.acquired()).isTrue();
        assertThat(result.snapshotsDeleted()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE id=?", Integer.class, expired)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, expired)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_cursors WHERE snapshot_id=?", Integer.class, expired)).isZero();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    @EnabledIfSystemProperty(named = "sync.retention.benchmark", matches = "true")
    void expiredLogAndCursorBacklogMakesBoundedProgressEachTick() {
        oldLogs(10003);
        jdbc.update("""
                INSERT INTO sync_cursors(token_hash,device_id,farm_id,user_id,membership_id,farm_role,
                    scope_version,protocol_version,sequence,created_at,expires_at)
                SELECT md5(? || n::text)||md5(n::text || ?),?,?,?,?,'FARM_OWNER',0,1,0,
                    clock_timestamp()-interval '40 days',clock_timestamp()-interval '1 day'
                FROM generate_series(1,10002) n
                """, farm.toString(), farm.toString(), device, farm, user.getId(), membership);
        UUID expired = snapshot(0, true);
        long totalNanos = 0;
        int deletedLogs = 0, deletedCursors = 0, deletedSnapshots = 0;
        for (int tick = 1; tick <= 11; tick++) {
            long started = System.nanoTime();
            var result = retention.cleanFarm(farm);
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
            totalNanos += elapsed.toNanos();
            assertThat(result.acquired()).isTrue();
            assertThat(result.logsDeleted()).isBetween(0, 1000);
            assertThat(result.cursorsDeleted()).isBetween(0, 1000);
            assertThat(result.snapshotsDeleted()).isEqualTo(tick == 1 ? 1 : 0);
            assertThat(elapsed).isLessThan(Duration.ofSeconds(30));
            deletedLogs += result.logsDeleted();
            deletedCursors += result.cursorsDeleted();
            deletedSnapshots += result.snapshotsDeleted();
            assertThat(floor()).isEqualTo(Math.min(tick * 1000L, 10003L));
        }
        System.out.printf("SYNC_RETENTION_BACKLOG_10K ticks=11 elapsedMs=%d%n",
                Duration.ofNanos(totalNanos).toMillis());
        assertThat(deletedLogs).isEqualTo(10003);
        assertThat(deletedCursors).isEqualTo(10002);
        assertThat(deletedSnapshots).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE id=?", Integer.class, expired)).isZero();
    }

    @Test void savedCursorRecoveryDistinguishesExpiredKnownFromPurgedUnknownToken() throws Exception {
        String bearer = "Bearer " + jwt.generateToken(user);
        String snapshotCursor = json.readTree(mvc.perform(post("/sync/bootstrap")
                .header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("snapshotCursor").asText();
        String cursor = json.readTree(mvc.perform(get("/sync/bootstrap")
                .header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", snapshotCursor))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("changesCursor").asText();
        jdbc.update("UPDATE sync_cursors SET created_at=clock_timestamp()-interval '40 days', expires_at=clock_timestamp()-interval '1 day' WHERE farm_id=?", farm);
        mvc.perform(get("/sync/changes").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", cursor))
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SYNC_BOOTSTRAP_REQUIRED"));
        assertThat(retention.cleanFarm(farm).cursorsDeleted()).isEqualTo(1);
        mvc.perform(get("/sync/changes").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", cursor))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
    }

    @Test void cleanupOfPopulatedFarmPreservesOtherFarmsExpiredRowsAndSnapshotChildren() {
        oldLogs(2); UUID sourceSnapshot = snapshot(0, true); cursor(hash(), true);
        UUID otherFarm = UUID.randomUUID(), otherMember = UUID.randomUUID(), otherDevice = UUID.randomUUID();
        UUID otherSnapshot = UUID.randomUUID(); String otherCursor = hash();
        String otherName = "retention_other_" + otherFarm.toString().replace("-", "");
        User otherUser = users.save(User.builder().username(otherName).email(otherName + "@example.test").password("unused").build());
        try {
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Retention isolation fixture')", otherFarm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", otherMember, otherFarm, otherUser.getId());
            jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                    otherDevice, otherUser.getId(), otherMember, UUID.randomUUID());
            jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence) VALUES (?,1)", otherFarm);
            jdbc.update("INSERT INTO sync_change_logs(farm_id,sequence,entity_type,entity_id,operation,payload,changed_at) VALUES (?,1,'BARN',?,'UPSERT','{}',clock_timestamp()-interval '40 days')", otherFarm, UUID.randomUUID());
            jdbc.update("""
                    INSERT INTO sync_cursors(token_hash,device_id,farm_id,user_id,membership_id,farm_role,
                        scope_version,protocol_version,sequence,created_at,expires_at)
                    VALUES (?,?,?,?,?,'FARM_OWNER',0,1,0,clock_timestamp()-interval '40 days',clock_timestamp()-interval '2 days')
                    """, otherCursor, otherDevice, otherFarm, otherUser.getId(), otherMember);
            jdbc.update("""
                    INSERT INTO sync_snapshots(id,device_id,farm_id,user_id,membership_id,farm_role,
                        scope_version,protocol_version,watermark,created_at,expires_at)
                    SELECT ?,?,?,?,?,farm_role,scope_version,protocol_version,watermark,created_at,expires_at-interval '1 minute'
                    FROM sync_snapshots WHERE id=?
                    """, otherSnapshot, otherDevice, otherFarm, otherUser.getId(), otherMember, sourceSnapshot);
            jdbc.update("INSERT INTO sync_snapshot_items(snapshot_id,ordinal,entity_type,entity_id,payload) VALUES (?,1,'BARN',?,'{}')", otherSnapshot, UUID.randomUUID());
            jdbc.update("INSERT INTO sync_snapshot_cursors(token_hash,snapshot_id,after_ordinal) VALUES (?,?,0)", hash(), otherSnapshot);
            var result = retention.cleanFarm(farm);
            assertThat(result.logsDeleted()).isEqualTo(2);
            assertThat(result.cursorsDeleted()).isEqualTo(1);
            assertThat(result.snapshotsDeleted()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, otherFarm)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT retention_floor FROM sync_farm_counters WHERE farm_id=?", Long.class, otherFarm)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE token_hash=?", Integer.class, otherCursor)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE id=?", Integer.class, otherSnapshot)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_items WHERE snapshot_id=?", Integer.class, otherSnapshot)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshot_cursors WHERE snapshot_id=?", Integer.class, otherSnapshot)).isEqualTo(1);
        } finally {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.update("DELETE FROM sync_devices WHERE id=?", otherDevice);
                jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=?", otherFarm);
                jdbc.update("DELETE FROM sync_farm_counters WHERE farm_id=?", otherFarm);
                jdbc.update("DELETE FROM farm_memberships WHERE id=?", otherMember);
                jdbc.update("DELETE FROM farms WHERE id=?", otherFarm);
                users.deleteById(otherUser.getId());
            });
        }
    }

    @Test void repositoryKeysetCapsAtOneHundredIncludesInactiveAndExcludesBoundary() {
        UUID prefix = UUID.randomUUID(); long low = prefix.getLeastSignificantBits() & ~0xffffL;
        UUID boundary = new UUID(prefix.getMostSignificantBits(), low);
        List<UUID> ids = new ArrayList<>(); List<Object[]> fixtures = new ArrayList<>();
        for (int n = 1; n <= 102; n++) {
            UUID id = new UUID(prefix.getMostSignificantBits(), low + n);
            ids.add(id); fixtures.add(new Object[]{id, "Retention keyset fixture", n == 25 ? "SUSPENDED" : "ACTIVE"});
        }
        try {
            jdbc.batchUpdate("INSERT INTO farms(id,name,status) VALUES (?,?,?)", fixtures);
            var first = repository.farmsAfter(boundary);
            assertThat(first).containsExactlyElementsOf(ids.subList(0, 100));
            var second = repository.farmsAfter(first.getLast());
            assertThat(second).startsWith(ids.get(100), ids.get(101)).doesNotContain(first.getLast());
            assertThat(second.size()).isLessThanOrEqualTo(100);
        } finally {
            jdbc.batchUpdate("DELETE FROM farms WHERE id=?", ids.stream().map(id -> new Object[]{id}).toList());
        }
    }

    private String startSnapshot(UUID targetDevice) throws Exception {
        return json.readTree(mvc.perform(post("/sync/bootstrap")
                .header("Authorization", "Bearer " + jwt.generateToken(user)).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(targetDevice.toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", targetDevice))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("snapshotCursor").asText();
    }

    private UUID additionalDevice() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                id, user.getId(), membership, UUID.randomUUID());
        return id;
    }

    @Test void lowestOfSeveralLiveSnapshotsSurvivesCleanupAndCanComplete() throws Exception {
        oldLogs(4);
        String lowToken = startSnapshot(device);
        jdbc.update("UPDATE sync_snapshots SET watermark=1 WHERE device_id=?", device);
        UUID higherDevice = additionalDevice(), expiredDevice = additionalDevice();
        startSnapshot(higherDevice);
        jdbc.update("UPDATE sync_snapshots SET watermark=3 WHERE device_id=?", higherDevice);
        startSnapshot(expiredDevice);
        jdbc.update("UPDATE sync_snapshots SET watermark=0,created_at=clock_timestamp()-interval '2 hours',expires_at=clock_timestamp()-interval '1 hour' WHERE device_id=?", expiredDevice);
        var result = retention.cleanFarm(farm);
        assertThat(result.logsDeleted()).isEqualTo(1);
        assertThat(result.snapshotsDeleted()).isEqualTo(1);
        assertThat(floor()).isEqualTo(1);
        assertThat(sequences()).containsExactly(2L, 3L, 4L);
        mvc.perform(get("/sync/bootstrap").header("Authorization", "Bearer " + jwt.generateToken(user))
                .header("X-Farm-Id", farm).param("deviceId", device.toString()).param("cursor", lowToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.changesCursor").isNotEmpty());
        assertThat(jdbc.queryForObject("SELECT sequence FROM sync_cursors WHERE device_id=?", Long.class, device)).isEqualTo(1);
    }

    @Test void realFeedWaitsForCleanupThenRejectsUnexpiredCursorBelowCommittedFloor() throws Exception {
        String bearer = "Bearer " + jwt.generateToken(user);
        String snapshotToken = startSnapshot(device);
        String cursor = json.readTree(mvc.perform(get("/sync/bootstrap").header("Authorization", bearer)
                .header("X-Farm-Id", farm).param("deviceId", device.toString()).param("cursor", snapshotToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("data").path("changesCursor").asText();
        jdbc.update("UPDATE sync_snapshots SET created_at=clock_timestamp()-interval '2 hours', expires_at=clock_timestamp()-interval '1 hour' WHERE device_id=?", device);
        oldLogs(2);
        var cleanupHoldingLock = new CountDownLatch(1); var release = new CountDownLatch(1);
        var cleanupPid = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        SyncRetentionRepository target = AopTestUtils.getUltimateTargetObject(repository);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            cleanupPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            cleanupHoldingLock.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(target).purgePrefix(eq(farm), eq(0L), eq(2L));
        try {
            var cleanup = executor.submit(() -> retention.cleanFarm(farm));
            assertThat(cleanupHoldingLock.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> mvc.perform(get("/sync/changes")
                    .header("Authorization", bearer).header("X-Farm-Id", farm)
                    .param("deviceId", device.toString()).param("cursor", cursor))
                    .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SYNC_BOOTSTRAP_REQUIRED"))
                    .andReturn());
            boolean waiting = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT exists(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, cleanupPid.get()));
                if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
            }
            assertThat(waiting).as("HTTP feed must wait for the real cleanup transaction").isTrue();
            release.countDown();
            assertThat(cleanup.get(10, TimeUnit.SECONDS).logsDeleted()).isEqualTo(2);
            reader.get(10, TimeUnit.SECONDS);
            assertThat(floor()).isEqualTo(2);
            assertThat(sequences()).isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE farm_id=? AND expires_at>clock_timestamp()", Integer.class, farm)).isEqualTo(1);
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); reset(target);
        }
    }
}
