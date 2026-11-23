package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.sync.journal.SyncChange;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.Operation;
import com.smartcattle.core_service.domain.sync.journal.SyncChangeJournal;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.cfg.JsonNodeFeature;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncChangesIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired JsonMapper journalJson;
    @Autowired SyncChangeJournal journal;
    @Autowired PlatformTransactionManager transactions;
    private User user;
    private UUID farm, membership, device;
    private String bearer;

    @BeforeEach void setup() {
        String name = "feed_" + UUID.randomUUID().toString().replace("-", "");
        user = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        bearer = "Bearer " + jwt.generateToken(user);
        farm = UUID.randomUUID(); membership = UUID.randomUUID(); device = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, name);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", membership, farm, user.getId());
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')", device, user.getId(), membership, UUID.randomUUID());
    }

    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM sync_devices WHERE farm_membership_id=?", membership);
            for (String table : List.of("work_tasks", "vaccination_targets", "vaccination_schedules", "care_schedules",
                    "feeding_schedules", "feed_types", "barns", "sync_change_logs", "sync_farm_counters", "farm_memberships")) {
                jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farm);
            }
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            users.deleteById(user.getId());
        });
    }

    private String snapshotToken() throws Exception {
        return json.readTree(mvc.perform(post("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; }).contentType("application/json")
                .content(json.writeValueAsString(Map.of("deviceId", device))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").path("snapshotCursor").asText();
    }

    private String initialCursor() throws Exception {
        return json.readTree(mvc.perform(get("/sync/bootstrap").header("Authorization", bearer).header("X-Farm-Id", farm)
                .param("deviceId", device.toString()).param("cursor", snapshotToken()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").path("changesCursor").asText();
    }

    private ResultActions request(String cursor, int limit) throws Exception {
        return mvc.perform(get("/sync/changes").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .param("deviceId", device.toString()).param("cursor", cursor).param("limit", String.valueOf(limit)));
    }

    private JsonNode page(String cursor, int limit) throws Exception {
        return json.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(request(cursor, limit)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    private void append(EntityType type, UUID id, Operation operation, String payload) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> journal.append(new SyncChange(farm, type, id, operation,
                payload == null ? null : journalJson.reader().with(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(payload), null, user.getId())));
    }

    @Test void emptyFeedIssuesNextCursorWithoutAcknowledging() throws Exception {
        var result = page(initialCursor(), 100);
        assertThat(result.path("items").isEmpty()).isTrue();
        assertThat(result.path("hasMore").asBoolean()).isFalse();
        assertThat(result.path("nextCursor").asText()).matches("[A-Za-z0-9_-]{43}");
        assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", String.class, device)).isNull();
        assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
    }

    @Test void orderedPagesKeepHistoricalPayloadAndReceiveLaterCommits() throws Exception {
        String cursor = initialCursor(); UUID cattle = UUID.randomUUID(); UUID barn = UUID.randomUUID();
        append(EntityType.BARN, barn, Operation.UPSERT, "{\"name\":\"Original\"}");
        append(EntityType.CATTLE, cattle, Operation.UPSERT, "{\"code\":\"C1\"}");
        append(EntityType.CATTLE, cattle, Operation.DELETE, null);
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Live newer value',10,'ACTIVE')", barn, farm);
        var first = page(cursor, 2);
        assertThat(first.path("items").size()).isEqualTo(2);
        assertThat(first.path("items").get(0).path("data").path("name").asText()).isEqualTo("Original");
        assertThat(first.path("items").get(1).path("sequence").asLong()).isEqualTo(2);
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        assertThat(page(cursor, 2).path("items")).isEqualTo(first.path("items"));
        append(EntityType.BARN, barn, Operation.UPSERT, "{\"name\":\"Later commit\"}");
        var second = page(first.path("nextCursor").asText(), 2);
        assertThat(second.path("items").size()).isEqualTo(2);
        assertThat(second.path("items").get(0).path("operation").asText()).isEqualTo("DELETE");
        assertThat(second.path("items").get(0).path("data").isNull()).isTrue();
        assertThat(second.path("items").get(0).path("entityId").asText()).isEqualTo(cattle.toString());
        assertThat(second.path("items").get(1).path("sequence").asLong()).isEqualTo(4);
        assertThat(second.path("hasMore").asBoolean()).isFalse();
        mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", second.path("nextCursor").asText()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(4));
        assertThat(second.toString()).doesNotContain("changedBy", "deviceId", "purchasePrice");
    }

    @Test void decimalValueIsNotRoundedByFeedParsing() throws Exception {
        String cursor = initialCursor();
        append(EntityType.FEED_TYPE, UUID.randomUUID(), Operation.UPSERT, "{\"kgPerUnit\":0.1234567890123456789}");
        assertThat(page(cursor, 100).path("items").get(0).path("data").path("kgPerUnit").decimalValue())
                .isEqualByComparingTo(new BigDecimal("0.1234567890123456789"));
    }

    @ParameterizedTest @ValueSource(strings = {"FARM_OWNER", "FIELD_WORKER"})
    void unknownJournalEntityRequiresBootstrapWithoutAdvancingCursor(String role) throws Exception {
        jdbc.update("UPDATE farm_memberships SET farm_role=? WHERE id=?", role, membership);
        String cursor = initialCursor();
        append(EntityType.BARN, UUID.randomUUID(), Operation.UPSERT, "{\"name\":\"Unsupported event\"}");
        jdbc.update("UPDATE sync_change_logs SET entity_type='FUTURE_ENTITY' WHERE farm_id=?", farm);
        int before = jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE farm_id=?", Integer.class, farm);
        request(cursor, 100).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("SYNC_BOOTSTRAP_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE farm_id=?", Integer.class, farm)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
    }

    @ParameterizedTest @ValueSource(strings = {"scope", "role", "expiry", "floor", "device", "membership", "farm"})
    void eachPageRechecksBinding(String change) throws Exception {
        String cursor = initialCursor(); int expected;
        switch (change) {
            case "scope" -> { jdbc.update("UPDATE farm_memberships SET sync_scope_version=1 WHERE id=?", membership); expected=409; }
            case "role" -> { jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", membership); expected=409; }
            case "expiry" -> { jdbc.update("UPDATE sync_cursors SET created_at=clock_timestamp()-interval '40 days',expires_at=clock_timestamp()-interval '1 day' WHERE device_id=?", device); expected=410; }
            case "floor" -> { jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence,retention_floor) VALUES (?,1,1)", farm); expected=410; }
            case "device" -> { jdbc.update("UPDATE sync_devices SET status='REVOKED' WHERE id=?", device); expected=403; }
            case "membership" -> { jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership); expected=403; }
            default -> { jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm); expected=403; }
        }
        request(cursor, 100).andExpect(status().is(expected));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isEqualTo(1);
    }

    @ParameterizedTest @CsvSource({"changes,device", "changes,membership", "changes,user",
            "ack,device", "ack,membership", "ack,user"})
    void revocationCommittedDuringFarmLockWaitCannotServeChangesOrAck(String operation, String revoked) throws Exception {
        String cursor = initialCursor();
        int before = jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device);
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
                switch (revoked) {
                    case "device" -> jdbc.update("UPDATE sync_devices SET status='REVOKED' WHERE id=?", device);
                    case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
                    default -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", user.getId());
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> operation.equals("changes")
                    ? request(cursor, 100).andReturn()
                    : mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                            .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("deviceId", device, "cursor", cursor)))).andReturn());
            boolean waiting = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT exists(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, holderPid.get()));
                if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
            }
            assertThat(waiting).as("%s waits for the PostgreSQL farm lock", operation).isTrue();
            release.countDown(); writer.get(15, TimeUnit.SECONDS);
            var response = reader.get(15, TimeUnit.SECONDS).getResponse();
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(json.readTree(response.getContentAsString()).path("code").asText()).isEqualTo("FORBIDDEN");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
            assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", String.class, device)).isNull();
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest @CsvSource({"changes,scope", "changes,role", "ack,scope", "ack,role"})
    void roleOrScopeChangedDuringFarmLockWaitRejectsExistingCursor(String operation, String change) throws Exception {
        String cursor = initialCursor();
        int before = jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device);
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
                if (change.equals("scope")) jdbc.update("UPDATE farm_memberships SET sync_scope_version=sync_scope_version+1 WHERE id=?", membership);
                else jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", membership);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> operation.equals("changes")
                    ? request(cursor, 100).andReturn()
                    : mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                            .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("deviceId", device, "cursor", cursor)))).andReturn());
            boolean waiting = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT exists(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, holderPid.get()));
                if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
            }
            assertThat(waiting).as("%s waits for the PostgreSQL farm lock", operation).isTrue();
            release.countDown(); writer.get(15, TimeUnit.SECONDS);
            var response = reader.get(15, TimeUnit.SECONDS).getResponse();
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(json.readTree(response.getContentAsString()).path("code").asText()).isEqualTo("SYNC_SCOPE_CHANGED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
            assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", String.class, device)).isNull();
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest(name = "journal writer {0} while changes reader waits")
    @CsvSource({"commits,true", "rolls back,false"})
    void changesReaderSeesOnlyCommittedJournalAfterFarmLock(String outcome, boolean commit) throws Exception {
        String cursor = initialCursor();
        UUID barn = UUID.randomUUID();
        int cursorsBefore = jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device);
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        var holderPid = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        try {
            var writer = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                long sequence = journal.append(new SyncChange(farm, EntityType.BARN, barn, Operation.UPSERT,
                        journalJson.readTree("{\"name\":\"Pending\"}"), null, user.getId()));
                assertThat(sequence).isEqualTo(1);
                holderPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                locked.countDown();
                try { assertThat(release.await(15, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                if (!commit) tx.setRollbackOnly();
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = executor.submit(() -> request(cursor, 100).andReturn());
            boolean waiting = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT exists(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=any(pg_blocking_pids(pid)))
                        """, Boolean.class, holderPid.get()));
                if (!waiting) TimeUnit.MILLISECONDS.sleep(25);
            }
            assertThat(waiting).as("changes reader waits for uncommitted journal transaction").isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, farm)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device))
                    .isEqualTo(cursorsBefore);
            release.countDown(); writer.get(15, TimeUnit.SECONDS);
            var response = reader.get(15, TimeUnit.SECONDS).getResponse();
            assertThat(response.getStatus()).isEqualTo(200);
            JsonNode data = json.readTree(response.getContentAsString()).path("data");
            assertThat(data.path("items").size()).isEqualTo(commit ? 1 : 0);
            if (commit) {
                assertThat(data.path("items").get(0).path("entityId").asText()).isEqualTo(barn.toString());
                assertThat(data.path("items").get(0).path("data").path("name").asText()).isEqualTo("Pending");
                assertThat(data.path("items").get(0).path("sequence").asLong()).isEqualTo(1);
            }
            assertThat(data.path("hasMore").asBoolean()).isFalse();
            assertThat(data.path("nextCursor").asText()).matches("[A-Za-z0-9_-]{43}");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, farm))
                    .isEqualTo(commit ? 1 : 0);
            assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
            if (!commit) {
                append(EntityType.BARN, barn, Operation.UPSERT, "{\"name\":\"Committed later\"}");
                JsonNode later = page(data.path("nextCursor").asText(), 100);
                assertThat(later.path("items").size()).isEqualTo(1);
                assertThat(later.path("items").get(0).path("entityId").asText()).isEqualTo(barn.toString());
                assertThat(later.path("items").get(0).path("sequence").asLong()).isEqualTo(1);
                assertThat(later.path("items").get(0).path("data").path("name").asText()).isEqualTo("Committed later");
            }
        } finally {
            release.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void missingJournalEntryCannotBeSilentlyAcknowledged() throws Exception {
        String cursor = initialCursor();
        append(EntityType.BARN, UUID.randomUUID(), Operation.UPSERT, "{}");
        append(EntityType.BARN, UUID.randomUUID(), Operation.UPSERT, "{}");
        jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=? AND sequence=1", farm);
        request(cursor, 100).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SYNC_BOOTSTRAP_REQUIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isEqualTo(1);
    }

    @Test void barnTombstoneIsDeliveredLikeCattleBecauseEveryMemberSeesBarns() throws Exception {
        String cursor = initialCursor(); UUID barn = UUID.randomUUID();
        append(EntityType.BARN, barn, Operation.UPSERT, "{\"name\":\"Tạo nhầm\"}");
        append(EntityType.BARN, barn, Operation.DELETE, null);
        var items = page(cursor, 10).path("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(1).path("entityType").asText()).isEqualTo("BARN");
        assertThat(items.get(1).path("operation").asText()).isEqualTo("DELETE");
        assertThat(items.get(1).path("data").isNull()).isTrue();
    }

    @Test void unsupportedTombstoneRequiresBootstrapRatherThanGuessingVisibility() throws Exception {
        String cursor = initialCursor();
        append(EntityType.WORK_TASK, UUID.randomUUID(), Operation.DELETE, null);
        request(cursor, 100).andExpect(status().isGone());
    }

    @Test void workerHiddenPagesAdvanceWhileOnlyAssignedEventsAreReturned() throws Exception {
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", membership);
        UUID barn=UUID.randomUUID(), feed=UUID.randomUUID(), feeding=UUID.randomUUID(), care=UUID.randomUUID();
        UUID vaccination=UUID.randomUUID(), work=UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Barn',10,'ACTIVE')",barn,farm);
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) VALUES (?,?,'Hay','kg',1,0,'ACTIVE')",feed,farm);
        jdbc.update("INSERT INTO feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,assigned_membership_id,status,created_by) VALUES (?,?,?,?,1,'08:00','2026-01-01','DAILY',?,'PLANNED',?)",feeding,farm,barn,feed,membership,user.getId());
        jdbc.update("INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) VALUES (?,?,?,'Inspect','2026-02-01 08:00','NORMAL',?,'PLANNED',?)",care,farm,barn,membership,user.getId());
        jdbc.update("INSERT INTO vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by) VALUES (?,?,'CATTLE','Vaccine','LSD','2 ml','2026-02-01',?,'PLANNED',?)",vaccination,farm,membership,user.getId());
        jdbc.update("INSERT INTO work_tasks(id,farm_id,feeding_schedule_id,scheduled_at,assigned_membership_id,status,created_by) VALUES (?,?,?,'2026-02-01 08:00',?,'PLANNED',?)",work,farm,feeding,membership,user.getId());
        String cursor=initialCursor();
        String own="{\"assignedMembershipId\":\""+membership+"\",\"status\":\"PLANNED\"}";
        String hidden="{\"assignedMembershipId\":\""+UUID.randomUUID()+"\"}";
        append(EntityType.FEEDING_SCHEDULE,feeding,Operation.UPSERT,hidden);
        append(EntityType.CARE_SCHEDULE,care,Operation.UPSERT,hidden);
        append(EntityType.VACCINATION_SCHEDULE,vaccination,Operation.UPSERT,hidden);
        append(EntityType.WORK_TASK,work,Operation.UPSERT,hidden);
        append(EntityType.VACCINATION_TARGET,UUID.randomUUID(),Operation.UPSERT,"{\"scheduleId\":\""+UUID.randomUUID()+"\"}");
        append(EntityType.FEEDING_SCHEDULE,feeding,Operation.UPSERT,own);
        append(EntityType.CARE_SCHEDULE,care,Operation.UPSERT,own);
        append(EntityType.VACCINATION_SCHEDULE,vaccination,Operation.UPSERT,own);
        append(EntityType.WORK_TASK,work,Operation.UPSERT,own);
        append(EntityType.VACCINATION_TARGET,UUID.randomUUID(),Operation.UPSERT,"{\"scheduleId\":\""+vaccination+"\"}");
        append(EntityType.BARN,barn,Operation.UPSERT,"{\"name\":\"Visible\"}");
        var first=page(cursor,5);
        assertThat(first.path("items").isEmpty()).isTrue();
        assertThat(first.path("hasMore").asBoolean()).isTrue();
        var second=page(first.path("nextCursor").asText(),5);
        assertThat(second.path("items").size()).isEqualTo(5);
        assertThat(second.path("items").get(0).path("sequence").asLong()).isEqualTo(6);
        assertThat(second.path("items").get(4).path("sequence").asLong()).isEqualTo(10);
        var last=page(second.path("nextCursor").asText(),5);
        assertThat(last.path("items").size()).isEqualTo(1);
        assertThat(last.path("items").get(0).path("sequence").asLong()).isEqualTo(11);
        assertThat(last.path("hasMore").asBoolean()).isFalse();
        // Current policy must also hold, even if a source was changed without a scope bump.
        jdbc.update("UPDATE feeding_schedules SET assigned_membership_id=null WHERE id=?",feeding);
        assertThat(page(first.path("nextCursor").asText(),1).path("items").isEmpty()).isTrue();
        jdbc.update("UPDATE farm_memberships SET sync_scope_version=1 WHERE id=?",membership);
        request(last.path("nextCursor").asText(),100).andExpect(status().isConflict());
    }

    @Test void journalFromAnotherFarmIsNotReturned() throws Exception {
        String cursor=initialCursor(); UUID foreign=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign feed')",foreign);
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> journal.append(new SyncChange(foreign,
                    EntityType.BARN,UUID.randomUUID(),Operation.UPSERT,journalJson.createObjectNode().put("name","Secret"),null,null)));
            assertThat(page(cursor,100).path("items").isEmpty()).isTrue();
            mvc.perform(get("/sync/changes").header("Authorization",bearer).header("X-Farm-Id",foreign)
                    .param("deviceId",device.toString()).param("cursor",cursor)).andExpect(status().isForbidden());
        } finally {
            jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=?",foreign);
            jdbc.update("DELETE FROM sync_farm_counters WHERE farm_id=?",foreign);
            jdbc.update("DELETE FROM farms WHERE id=?",foreign);
        }
    }

    @Test void defaultAndMaximumLimitsBoundScanning() throws Exception {
        String cursor=initialCursor();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for(int i=0;i<201;i++) journal.append(new SyncChange(farm,EntityType.BARN,UUID.randomUUID(),Operation.UPSERT,
                    journalJson.createObjectNode().put("name","Barn "+i),null,user.getId()));
        });
        mvc.perform(get("/sync/changes").header("Authorization",bearer).header("X-Farm-Id",farm)
                .param("deviceId",device.toString()).param("cursor",cursor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(100));
        var maximum=page(cursor,200);
        assertThat(maximum.path("items").size()).isEqualTo(200);
        assertThat(maximum.path("hasMore").asBoolean()).isTrue();
        assertThat(page(maximum.path("nextCursor").asText(),200).path("items").size()).isEqualTo(1);
    }

    @Test void invalidTokenAndPageSizeCannotMintProgress() throws Exception {
        String cursor = initialCursor();
        for (String invalid : List.of("0", "A".repeat(43), snapshotToken())) request(invalid,100).andExpect(status().isBadRequest());
        for (int invalid : List.of(0, -1, 201)) request(cursor,invalid).andExpect(status().isBadRequest());
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'IOS','1.0')", second,user.getId(),membership,UUID.randomUUID());
        mvc.perform(get("/sync/changes").header("Authorization",bearer).header("X-Farm-Id",farm)
                .param("deviceId",second.toString()).param("cursor",cursor)).andExpect(status().isBadRequest());
        mvc.perform(get("/sync/changes").param("deviceId",device.toString()).param("cursor",cursor)).andExpect(status().isUnauthorized());
        mvc.perform(get("/sync/changes").header("Authorization",bearer)
                .param("deviceId",device.toString()).param("cursor",cursor)).andExpect(status().isBadRequest());
    }
}
