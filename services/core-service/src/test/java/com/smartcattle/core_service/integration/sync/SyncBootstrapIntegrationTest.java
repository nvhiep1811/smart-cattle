package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapRepository;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader.Projection;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.math.BigDecimal;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncBootstrapIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean SyncSnapshotProjectionReader projectionReader;
    @MockitoSpyBean SyncBootstrapRepository snapshots;
    private User user;
    private UUID farm;
    private UUID device;
    private UUID membership;
    private String bearer;
    private User otherUser;

    @BeforeEach void setup() {
        String name = "bootstrap_" + UUID.randomUUID().toString().replace("-", "");
        user = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        bearer = "Bearer " + tokens.generateToken(user);
        farm = UUID.randomUUID(); device = UUID.randomUUID(); membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, name);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", membership, farm, user.getId());
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                device, user.getId(), membership, UUID.randomUUID());
    }

    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            if (farm != null) {
                jdbc.update("DELETE FROM sync_devices WHERE farm_membership_id IN (SELECT id FROM farm_memberships WHERE farm_id=?)", farm);
                for (String table : List.of("work_tasks", "vaccination_records", "vaccination_targets", "vaccination_schedules",
                        "care_records", "care_schedules", "daily_feed_logs", "feeding_schedules", "feed_types", "growth_records",
                        "cattle_intake_records", "cattle", "production_batches", "barns", "sync_change_logs", "sync_farm_counters", "farm_memberships")) {
                    jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farm);
                }
                jdbc.update("DELETE FROM farms WHERE id=?", farm);
            }
            if (user != null) users.deleteById(user.getId());
            if (otherUser != null) users.deleteById(otherUser.getId());
        });
    }

    private String start() throws Exception {
        return json.readTree(mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").path("snapshotCursor").asText();
    }

    private JsonNode page(String cursor, int limit) throws Exception {
        return json.readTree(mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .param("deviceId", device.toString()).param("cursor", cursor).param("limit", String.valueOf(limit)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void emptyBootstrapReturnsAckableCursorOnlyAfterReadingTheLastPage() throws Exception {
        String snapshotCursor = start();
        mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", snapshotCursor))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
        var result = page(snapshotCursor, 100);
        assertThat(result.path("items").isEmpty()).isTrue();
        assertThat(result.path("hasMore").asBoolean()).isFalse();
        assertThat(result.path("changesCursor").asText()).matches("[A-Za-z0-9_-]{43}");
        mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", result.path("changesCursor").asText()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(0));
    }

    private UUID barn(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')", id, farm, name);
        return id;
    }

    @Test void pagesStayImmutableWhileSourceRowsChangeAndAckUsesOriginalWatermark() throws Exception {
        var original = List.of(barn("Original A"), barn("Original B"), barn("Original C"));
        jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence) VALUES (?,7)", farm);
        String initial = start();
        var first = page(initial, 1);
        assertThat(first.path("totalItems").asInt()).isEqualTo(3);
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        assertThat(first.path("changesCursor").isNull()).isTrue();
        jdbc.update("UPDATE barns SET name='Changed after snapshot' WHERE id=?", original.get(0));
        jdbc.update("DELETE FROM barns WHERE id=?", original.get(1));
        UUID newer = barn("New after snapshot");
        jdbc.update("UPDATE sync_farm_counters SET last_sequence=8 WHERE farm_id=?", farm);
        assertThat(page(initial, 1).path("items")).isEqualTo(first.path("items"));
        List<String> ids = new ArrayList<>(); List<String> names = new ArrayList<>();
        var current = first;
        while (true) {
            current.path("items").forEach(item -> { ids.add(item.path("entityId").asText()); names.add(item.path("data").path("name").asText()); });
            if (!current.path("hasMore").asBoolean()) break;
            current = page(current.path("nextPageCursor").asText(), 1);
        }
        assertThat(ids).containsExactlyInAnyOrderElementsOf(original.stream().map(id -> id.toString()).toList()).doesNotContain(newer.toString());
        assertThat(names).containsExactlyInAnyOrder("Original A", "Original B", "Original C");
        mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", current.path("changesCursor").asText()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(7));
    }

    @Test void startingAgainReplacesOnlyTheDevicesTemporarySnapshot() throws Exception {
        barn("Kept source"); String old = start(); String current = start();
        mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", old)).andExpect(status().isBadRequest());
        assertThat(page(current, 200).path("items").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_snapshots WHERE device_id=?", Integer.class, device)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings = {"scope", "role", "expiry", "protocol", "floor", "device", "membership", "farm"})
    void eachPageChecksCurrentScopeExpiryAndAccess(String change) throws Exception {
        String cursor = start(); int expected;
        switch (change) {
            case "scope" -> { jdbc.update("UPDATE farm_memberships SET sync_scope_version=1 WHERE id=?", membership); expected = 409; }
            case "role" -> { jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", membership); expected = 409; }
            case "expiry" -> { jdbc.update("UPDATE sync_snapshots SET created_at=clock_timestamp()-interval '2 hours',expires_at=clock_timestamp()-interval '1 hour' WHERE device_id=?", device); expected = 410; }
            case "protocol" -> { jdbc.update("UPDATE sync_snapshots SET protocol_version=2 WHERE device_id=?", device); expected = 410; }
            case "floor" -> { jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence,retention_floor) VALUES (?,1,1)", farm); expected = 410; }
            case "device" -> { jdbc.update("UPDATE sync_devices SET status='REVOKED' WHERE id=?", device); expected = 403; }
            case "membership" -> { jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership); expected = 403; }
            default -> { jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm); expected = 403; }
        }
        mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", cursor)).andExpect(status().is(expected));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isZero();
    }

    @Test void pageTokensCannotCrossDevicesOrBecomeNumericOffsets() throws Exception {
        String cursor = start(); UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'IOS','1.0')",
                second, user.getId(), membership, UUID.randomUUID());
        mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", second.toString()).param("cursor", cursor)).andExpect(status().isBadRequest());
        for (String invalid : List.of("1", "A".repeat(43), cursor + "x")) {
            mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                    .param("deviceId", device.toString()).param("cursor", invalid)).andExpect(status().isBadRequest());
        }
        for (String limit : List.of("0", "201", "-1")) {
            mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                    .param("deviceId", device.toString()).param("cursor", cursor).param("limit", limit)).andExpect(status().isBadRequest());
        }
    }

    @Test void sourceRowsPredatingJournalAreIncludedWithoutFinancialFields() throws Exception {
        seedAllProjections();
        var response = page(start(), 200);
        Set<String> types = new HashSet<>(); response.path("items").forEach(item -> types.add(item.path("entityType").asText()));
        assertThat(types).containsExactlyInAnyOrder("CATTLE", "BARN", "PRODUCTION_BATCH", "GROWTH_RECORD", "FEED_TYPE",
                "FEEDING_SCHEDULE", "DAILY_FEED_LOG", "CARE_SCHEDULE", "CARE_RECORD", "VACCINATION_SCHEDULE",
                "VACCINATION_TARGET", "VACCINATION_RECORD", "WORK_TASK");
        assertThat(response.path("items").size()).isEqualTo(13);
        assertThat(response.toString()).doesNotContain("purchasePrice", "referencePrice", "unitPrice", "costAmount", "adgKgPerDay", "occupancy");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void snapshotPreservesExactDecimalsInStorageAndHttpPages() throws Exception {
        seedAllProjections();
        BigDecimal expected = new BigDecimal("0.1234567890123456789");
        jdbc.update("UPDATE feed_types SET kg_per_unit=? WHERE farm_id=?", expected, farm);
        String cursor = start();
        BigDecimal stored = jdbc.queryForObject("""
                SELECT (i.payload->>'kgPerUnit')::numeric FROM sync_snapshot_items i
                JOIN sync_snapshots s ON s.id=i.snapshot_id
                WHERE s.device_id=? AND i.entity_type='FEED_TYPE'
                """, BigDecimal.class, device);
        // Independently exercise page decoding with an exact stored value, even if creation rounded it.
        jdbc.update("""
                UPDATE sync_snapshot_items i SET payload=jsonb_set(i.payload,'{kgPerUnit}',to_jsonb(?::numeric))
                FROM sync_snapshots s WHERE s.id=i.snapshot_id AND s.device_id=? AND i.entity_type='FEED_TYPE'
                """, expected, device);
        String body = mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", cursor).param("limit", "200"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var exactJson = json.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        JsonNode items = exactJson.readTree(body).path("data").path("items");
        BigDecimal served = null;
        for (JsonNode item : items) {
            if (item.path("entityType").asText().equals("FEED_TYPE")) {
                served = item.path("data").path("kgPerUnit").decimalValue();
            }
        }
        var assertions = new SoftAssertions();
        assertions.assertThat(stored).as("materialized decimal").isEqualByComparingTo(expected);
        assertions.assertThat(served).as("HTTP page decimal").isEqualByComparingTo(expected);
        assertions.assertAll();
    }

    @Test void workerSnapshotFiltersSchedulesTargetsAndTasksWithoutHidingPermittedRecords() throws Exception {
        seedAllProjections();
        String name = "other_" + UUID.randomUUID().toString().replace("-", "");
        otherUser = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        UUID otherMembership = UUID.randomUUID();
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", membership);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", otherMembership, farm, otherUser.getId());
        for (String table : List.of("feeding_schedules", "care_schedules", "vaccination_schedules", "work_tasks")) {
            jdbc.update("UPDATE " + table + " SET assigned_membership_id=? WHERE farm_id=?", otherMembership, farm);
        }
        var response = page(start(), 200);
        Set<String> types = new HashSet<>(); response.path("items").forEach(item -> types.add(item.path("entityType").asText()));
        assertThat(types).containsExactlyInAnyOrder("CATTLE", "BARN", "PRODUCTION_BATCH", "GROWTH_RECORD", "FEED_TYPE", "DAILY_FEED_LOG", "CARE_RECORD", "VACCINATION_RECORD");
    }

    @Test void materializationActuallyRunsAtRepeatableRead() throws Exception {
        List<String> observedIsolation = new ArrayList<>();
        doAnswer(invocation -> {
            observedIsolation.add(jdbc.queryForObject("SHOW transaction_isolation", String.class));
            return invocation.callRealMethod();
        }).when(AopTestUtils.<SyncSnapshotProjectionReader>getUltimateTargetObject(projectionReader))
                .count(any(Projection.class), any(Binding.class));
        barn("Isolation");
        assertThat(page(start(), 100).path("items").size()).isEqualTo(1);
        assertThat(observedIsolation).isNotEmpty().allMatch("repeatable read"::equals);
    }

    @Test void httpPageReadsCurrentAccessAtReadCommitted() throws Exception {
        barn("Page isolation");
        String cursor = start();
        List<String> observedIsolation = new ArrayList<>();
        doAnswer(call -> {
            observedIsolation.add(jdbc.queryForObject("SHOW transaction_isolation", String.class));
            return call.callRealMethod();
        }).when(AopTestUtils.<SyncBootstrapRepository>getUltimateTargetObject(snapshots))
                .find(anyString(), any(Binding.class));
        assertThat(page(cursor, 100).path("items").size()).isEqualTo(1);
        assertThat(observedIsolation).containsExactly("read committed");
    }

    @ParameterizedTest @ValueSource(strings = {"POST", "GET"})
    void membershipRevokedWhileWaitingForFarmLockCannotCreateOrServeSnapshot(String method) throws Exception {
        barn("Protected snapshot");
        String cursor = start();
        UUID original = jdbc.queryForObject("SELECT id FROM sync_snapshots WHERE device_id=?", UUID.class, device);
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        var holderPid = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        try {
            var writer = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                holderPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                locked.countDown();
                try { assertThat(release.await(15, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> {
                var request = method.equals("POST")
                        ? post("/sync/bootstrap").contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device)))
                        : get("/sync/bootstrap").param("deviceId", device.toString()).param("cursor", cursor);
                return mvc.perform(request.header("Authorization", bearer).header("X-Farm-Id", farm)
                        .with(r -> { r.setRemoteAddr(device.toString()); return r; })).andReturn();
            });
            boolean waiting = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT exists(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, holderPid.get()));
                if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
            }
            assertThat(waiting).as("request must reach the held PostgreSQL farm lock").isTrue();
            release.countDown(); writer.get(10, TimeUnit.SECONDS);
            var response = reader.get(10, TimeUnit.SECONDS).getResponse();
            // RR cannot refresh its view: a concurrently changed grant must abort creation.
            // RC page reads can directly observe the revoked membership after the lock wait.
            assertThat(response.getStatus()).as("revoked membership after %s lock wait", method)
                    .isEqualTo(method.equals("POST") ? 409 : 403);
            assertThat(json.readTree(response.getContentAsString()).path("code").asText())
                    .isEqualTo(method.equals("POST") ? "CONFLICT" : "FORBIDDEN");
            assertThat(jdbc.queryForList("SELECT id FROM sync_snapshots WHERE device_id=?", UUID.class, device)).containsExactly(original);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isZero();
            mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                    .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                    .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void bootstrapCannotReadSourceRowsFromAnotherFarm() throws Exception {
        UUID foreignFarm = UUID.randomUUID(); UUID foreignBarn = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign fixture')", foreignFarm);
        try {
            jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Foreign barn',10,'ACTIVE')", foreignBarn, foreignFarm);
            UUID ownBarn = barn("Own barn");
            var result = page(start(), 100);
            assertThat(result.path("items").size()).isEqualTo(1);
            assertThat(result.path("items").get(0).path("entityId").asText()).isEqualTo(ownBarn.toString());
            mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", foreignFarm)
                    .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))))
                    .andExpect(status().isForbidden());
        } finally {
            jdbc.update("DELETE FROM barns WHERE id=?", foreignBarn);
            jdbc.update("DELETE FROM farms WHERE id=?", foreignFarm);
        }
    }

    @Test void malformedOrUnauthenticatedBootstrapRequestIsRejected() throws Exception {
        mvc.perform(post("/sync/bootstrap").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/sync/bootstrap").header("Authorization", bearer)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device))))
                .andExpect(status().isBadRequest());
    }

    private void seedAllProjections() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            UUID barn = barn("Source barn"); UUID batch = UUID.randomUUID(); UUID cattle = UUID.randomUUID(); UUID feed = UUID.randomUUID();
            UUID feeding = UUID.randomUUID(); UUID care = UUID.randomUUID(); UUID vaccination = UUID.randomUUID(); UUID target = UUID.randomUUID();
            jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) VALUES (?,?,'Batch','2026-01-01','ACTIVE')", batch, farm);
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,estimated_age_months,barn_id,production_batch_id) VALUES (?,?,'C1','Angus','MALE',12,?,?)", cattle, farm, barn, batch);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) VALUES (?,?,?,'Source','2026-01-01',999999,100,'Healthy',?)", UUID.randomUUID(), farm, cattle, user.getId());
            jdbc.update("INSERT INTO growth_records(id,farm_id,cattle_id,measured_at,weight_kg,created_by) VALUES (?,?,?,'2026-02-01 09:00',110,?)", UUID.randomUUID(), farm, cattle, user.getId());
            jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) VALUES (?,?,'Hay','kg',1,7777,'ACTIVE')", feed, farm);
            jdbc.update("INSERT INTO feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,assigned_membership_id,status,created_by) VALUES (?,?,?,?,1,'08:00','2026-01-01','DAILY',?,'PLANNED',?)", feeding, farm, barn, feed, membership, user.getId());
            jdbc.update("INSERT INTO daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,status,created_by) VALUES (?,?,?,?,'2026-02-01 08:00',1,'kg',7777,1,7777,'ACTIVE',?)", UUID.randomUUID(), farm, barn, feed, user.getId());
            jdbc.update("INSERT INTO care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) VALUES (?,?,?,'Inspect','2026-02-01 08:00','NORMAL',?,'PLANNED',?)", care, farm, cattle, membership, user.getId());
            jdbc.update("INSERT INTO care_records(id,farm_id,cattle_id,performed_at,content,result,created_by) VALUES (?,?,?,'2026-02-01 08:00','Inspect','Healthy',?)", UUID.randomUUID(), farm, cattle, user.getId());
            jdbc.update("INSERT INTO vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by) VALUES (?,?,'CATTLE','Vaccine','LSD','2 ml','2026-02-01',?,'PLANNED',?)", vaccination, farm, membership, user.getId());
            jdbc.update("INSERT INTO vaccination_targets(id,farm_id,schedule_id,cattle_id,status) VALUES (?,?,?,?,'PENDING')", target, farm, vaccination, cattle);
            jdbc.update("INSERT INTO vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,created_by) VALUES (?,?,?,'Vaccine','2 ml','2026-02-01 08:00',?)", UUID.randomUUID(), farm, cattle, user.getId());
            jdbc.update("INSERT INTO work_tasks(id,farm_id,feeding_schedule_id,scheduled_at,assigned_membership_id,status,created_by) VALUES (?,?,?,'2026-02-01 08:00',?,'PLANNED',?)", UUID.randomUUID(), farm, feeding, membership, user.getId());
        });
    }
}
