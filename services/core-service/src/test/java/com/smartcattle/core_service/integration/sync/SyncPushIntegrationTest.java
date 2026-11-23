package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncPushIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user, UUID device, UUID cattle, UUID barn, UUID feed) { }
    private final List<Actor> actors = new ArrayList<>();

    private JsonNode call(String token, UUID farm, String route, Object body, int expected) throws Exception {
        var request = post(route).header("Idempotency-Key", UUID.randomUUID()).with(r -> {
            r.setRemoteAddr("sync-push-" + farm); return r;
        });
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (farm != null) request.header("X-Farm-Id", farm);
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).path("data");
    }
    private UUID id(JsonNode node) { return UUID.fromString(node.path("id").asText()); }
    private Actor fixture() throws Exception {
        String name = "push_" + UUID.randomUUID().toString().replace("-", "");
        var created = call(null, UUID.randomUUID(), "/test/farms", Map.of("username", name,
                "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        String token = created.path("token").asText();
        UUID farm = UUID.fromString(created.at("/user/memberships/0/farmId").asText());
        UUID user = UUID.fromString(created.at("/user/id").asText());
        actors.add(new Actor(token, farm, user, null, null, null, null));
        UUID device = id(call(token, farm, "/sync/devices", Map.of("installationId", UUID.randomUUID(), "platform", "ANDROID", "appVersion", "1.0"), 200));
        UUID barn = id(call(token, farm, "/barns", Map.of("name", "Barn", "capacity", 20), 201));
        var cattleBody = new HashMap<String,Object>(Map.of("code", "COW", "breed", "Brahman", "sex", "MALE", "source", "Purchased",
                "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        cattleBody.put("barnId", barn);
        cattleBody.put("birthDate", "2024-01-01");
        UUID cattle = id(call(token, farm, "/cattle", cattleBody, 201));
        UUID feed = id(call(token, farm, "/feed-types", Map.of("name", "Hay", "unit", "kg", "kgPerUnit", 1, "referencePrice", 10), 201));
        return new Actor(token, farm, user, device, cattle, barn, feed);
    }
    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
        jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
        for (var a : actors) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('sync_push_receipts') is not null", Boolean.class)))
                jdbc.update("delete from sync_push_receipts where farm_id=?", a.farm());
            jdbc.update("delete from sync_devices where user_id=?", a.user());
            for (String table : List.of("notifications", "expense_records", "cattle_batch_memberships", "vaccination_records", "operations_audit_logs", "care_records", "daily_feed_logs", "feed_types",
                    "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_intake_records", "cattle", "barns", "farm_subscriptions", "farm_memberships"))
                jdbc.update("delete from " + table + " where farm_id=?", a.farm());
            jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
            jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
            jdbc.update("delete from farms where id=?", a.farm());
            jdbc.update("delete from users where id=?", a.user());
        }
        });
    }
    private Map<String,Object> growth(UUID op, UUID cattle, int weight) {
        return Map.of("operationId", op, "type", "GROWTH_RECORD_CREATE", "entityId", cattle,
                "payload", Map.of("measuredAt", "2026-09-01T08:%02d:00".formatted(weight % 60), "weightKg", weight));
    }
    private JsonNode push(Actor a, List<?> operations) throws Exception {
        return call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", operations), 200).path("results");
    }
    @Test void appliesAllFourTypesAndReplaysWithoutDuplicatingRecords() throws Exception {
        var a = fixture();
        var operations = List.of(growth(UUID.randomUUID(), a.cattle(), 240),
                Map.of("operationId", UUID.randomUUID(), "type", "FEED_LOG_CREATE", "payload", Map.of("barnId", a.barn(), "feedTypeId", a.feed(), "actualQuantity", 2, "fedAt", "2026-09-01T09:00:00")),
                Map.of("operationId", UUID.randomUUID(), "type", "CARE_RECORD_CREATE", "payload", Map.of("cattleId", a.cattle(), "performedAt", "2026-09-01T09:00:00", "content", "Care", "result", "Done")),
                Map.of("operationId", UUID.randomUUID(), "type", "VACCINATION_RECORD_CREATE", "payload", Map.of("cattleId", a.cattle(), "vaccinatedAt", "2026-09-01T09:00:00", "vaccineName", "Vaccine", "dosage", "1 ml")));
        var applied = push(a, operations); var replay = push(a, operations);
        for (int i = 0; i < 4; i++) {
            assertThat(applied.get(i).path("status").asText()).isEqualTo("APPLIED");
            assertThat(replay.get(i).path("status").asText()).isEqualTo("REPLAYED");
            assertThat(replay.get(i).path("resourceId")).isEqualTo(applied.get(i).path("resourceId"));
        }
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isEqualTo(4);
    }
    @Test void conflictsDoNotRollbackOtherOperationsAndRevocationBlocksReplay() throws Exception {
        var a = fixture(); UUID op = UUID.randomUUID();
        push(a, List.of(growth(op, a.cattle(), 240)));
        var result = push(a, List.of(growth(op, a.cattle(), 250), growth(UUID.randomUUID(), a.cattle(), 260)));
        assertThat(result.get(0).path("status").asText()).isEqualTo("CONFLICT");
        assertThat(result.get(1).path("status").asText()).isEqualTo("APPLIED");
        call(a.token(), a.farm(), "/sync/devices/" + a.device() + "/revoke", null, 200);
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", List.of(growth(op, a.cattle(), 240))), 403);
    }
    @Test void rejectsWrongDeviceAndInvalidBatchBeforeAnyWrite() throws Exception {
        var a = fixture(); var b = fixture();
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", b.device(), "operations", List.of(growth(UUID.randomUUID(), a.cattle(), 240))), 403);
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", List.of(
                growth(UUID.randomUUID(), a.cattle(), 240), Map.of("operationId", UUID.randomUUID(), "type", "ARBITRARY", "payload", Map.of()))), 400);
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
    }

    @Test void concurrentRetriesCommitOnlyOneGrowthAndOneReceipt() throws Exception {
        var a = fixture(); var operation = growth(UUID.randomUUID(), a.cattle(), 240);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> push(a, List.of(operation)).get(0).path("status").asText());
            var second = pool.submit(() -> push(a, List.of(operation)).get(0).path("status").asText());
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("APPLIED", "REPLAYED");
            assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isEqualTo(1);
        } finally { pool.shutdownNow(); assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }

    @Test void rejectsOversizedBodyAndInvalidBatchWithoutWriting() throws Exception {
        var a = fixture();
        var operation = growth(UUID.randomUUID(), a.cattle(), 240);
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", List.of(operation, operation)), 400);
        var oversizedBatch = new ArrayList<Map<String,Object>>();
        for (int i = 0; i < 51; i++) oversizedBatch.add(growth(UUID.randomUUID(), a.cattle(), 240));
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", oversizedBatch), 400);
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", List.of()), 400);
        mvc.perform(post("/sync/push").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", a.farm()).contentType("application/json")
                .content(" ".repeat(256 * 1024 + 1)))
                .andExpect(status().isContentTooLarge());
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from growth_records where farm_id=?", Integer.class, a.farm())).isZero();
    }

    @Test void workerCanPushButDisabledMembershipCannotReplay() throws Exception {
        var a = fixture();
        // Use the existing token to prove authorization reads current membership, not stale token roles.
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?", a.farm(), a.user());
        var operation = growth(UUID.randomUUID(), a.cattle(), 240);
        assertThat(push(a, List.of(operation)).get(0).path("status").asText()).isEqualTo("APPLIED");
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?", a.farm(), a.user());
        call(a.token(), a.farm(), "/sync/push", Map.of("deviceId", a.device(), "operations", List.of(operation)), 403);
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isEqualTo(1);
    }

    @Test void queuedGrowthCannotWriteToSoldOrExitedCattle() throws Exception {
        var a = fixture();
        // Seed terminal states; sale/exit workflows themselves have separate integration coverage.
        for (String terminal : List.of("SOLD", "EXITED")) {
            jdbc.update("update cattle set status=? where farm_id=? and id=?", terminal, a.farm(), a.cattle());
            var result = push(a, List.of(growth(UUID.randomUUID(), a.cattle(), 240))).get(0);
            assertThat(result.path("status").asText()).isEqualTo("CONFLICT");
        }
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from growth_records where farm_id=?", Integer.class, a.farm())).isZero();
    }

    @Test void queuedCareCannotCompleteCancelledSchedule() throws Exception {
        var a = fixture(); UUID schedule = UUID.randomUUID();
        jdbc.update("""
                insert into care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,status,created_by)
                values (?,?,?,'Care',timestamp '2026-09-01 08:00:00','NORMAL','PLANNED',?)
                """, schedule, a.farm(), a.cattle(), a.user());
        try {
            var operation = Map.of("operationId", UUID.randomUUID(), "type", "CARE_RECORD_CREATE", "payload",
                    Map.of("cattleId", a.cattle(), "scheduleId", schedule, "performedAt", "2026-09-01T09:00:00", "content", "Care", "result", "Done"));
            jdbc.update("update care_schedules set status='CANCELLED' where id=?", schedule);
            assertThat(push(a, List.of(operation)).get(0).path("status").asText()).isEqualTo("CONFLICT");
            assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?", Integer.class, a.farm())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
        } finally {
            jdbc.update("delete from care_records where farm_id=? and schedule_id=?", a.farm(), schedule);
            jdbc.update("delete from care_schedules where farm_id=? and id=?", a.farm(), schedule);
        }
    }

    @Test void directCareBeforeIntakeIsRejectedWithoutWrites() throws Exception {
        var a = fixture();
        String key = UUID.randomUUID().toString();
        Long changesBefore = jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, a.farm());
        Long auditBefore = jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?", Long.class, a.farm());
        Long receiptsBefore = jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?", Long.class, a.farm());
        var body = Map.of("cattleId", a.cattle(), "performedAt", "2025-12-31T23:59:59", "content", "Care", "result", "Done");

        mvc.perform(post("/care-records").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", a.farm()).header("Idempotency-Key", key)
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?", Long.class, a.farm())).isEqualTo(receiptsBefore);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key=?", Integer.class, a.farm(), key)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?", Long.class, a.farm())).isEqualTo(auditBefore);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, a.farm())).isEqualTo(changesBefore);
    }

    @Test void syncCareBeforeIntakeIsRejectedWithoutReceiptsAndCanBeCorrected() throws Exception {
        var a = fixture();
        UUID operationId = UUID.randomUUID();
        String commandKey = "sync:" + a.device() + ":" + operationId;
        Long changesBefore = jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, a.farm());
        Long auditBefore = jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?", Long.class, a.farm());
        Long receiptsBefore = jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?", Long.class, a.farm());
        var operation = Map.of("operationId", operationId, "type", "CARE_RECORD_CREATE", "payload",
                Map.of("cattleId", a.cattle(), "performedAt", "2025-12-31T23:59:59", "content", "Care", "result", "Done"));

        var rejected = push(a, List.of(operation)).get(0);
        assertThat(rejected.path("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.path("code").asText()).isEqualTo("INVALID_INPUT");
        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?", Long.class, a.farm())).isEqualTo(receiptsBefore);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key=?", Integer.class, a.farm(), commandKey)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?", Long.class, a.farm())).isEqualTo(auditBefore);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, a.farm())).isEqualTo(changesBefore);

        // A rejected operation must not reserve either idempotency layer: correct the date with the same operation ID.
        var corrected = Map.of("operationId", operationId, "type", "CARE_RECORD_CREATE", "payload",
                Map.of("cattleId", a.cattle(), "performedAt", "2026-01-01T00:00:00", "content", "Care", "result", "Done"));
        var applied = push(a, List.of(corrected)).get(0);
        assertThat(applied.path("status").asText()).isEqualTo("APPLIED");
        var replay = push(a, List.of(corrected)).get(0);
        assertThat(replay.path("status").asText()).isEqualTo("REPLAYED");
        assertThat(replay.path("resourceId")).isEqualTo(applied.path("resourceId"));
        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?", Integer.class, a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?", Integer.class, a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key=?", Integer.class, a.farm(), commandKey)).isEqualTo(1);
    }

    @Test void careOnIntakeDateIsAcceptedThroughHttpAndSync() throws Exception {
        var a = fixture();
        // Entry is a LocalDate, not a timestamp: midnight on that date is valid even though the profile was created later.
        var body = Map.of("cattleId", a.cattle(), "performedAt", "2026-01-01T00:00:00", "content", "Care", "result", "Done");
        var direct = call(a.token(), a.farm(), "/care-records", body, 201);
        assertThat(direct.path("performedAt").asText()).startsWith("2026-01-01T00:00");
        var applied = push(a, List.of(Map.of("operationId", UUID.randomUUID(), "type", "CARE_RECORD_CREATE", "payload", body))).get(0);
        assertThat(applied.path("status").asText()).isEqualTo("APPLIED");
        assertThat(applied.path("resourceId").asText()).isNotEqualTo(direct.path("id").asText());
        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=? and performed_at=timestamp '2026-01-01 00:00:00'",
                Integer.class, a.farm())).isEqualTo(2);
    }

    @Test void failedReceiptRollsBackGrowthAndDomainReceiptAndCanBeRetried() throws Exception {
        var a = fixture(); UUID op = UUID.randomUUID(); var operation = growth(op, a.cattle(), 240);
        int before = jdbc.queryForObject("select count(*) from growth_records where farm_id=?", Integer.class, a.farm());
        String constraint = "test_sync_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE sync_push_receipts ADD CONSTRAINT " + constraint + " CHECK (operation_id <> '" + op + "'::uuid)");
        try {
            assertThat(push(a, List.of(operation)).get(0).path("status").asText()).isEqualTo("CONFLICT");
            assertThat(jdbc.queryForObject("select count(*) from growth_records where farm_id=?", Integer.class, a.farm())).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key=?", Integer.class,
                    a.farm(), "sync:" + a.device() + ":" + op)).isZero();
        } finally { jdbc.execute("ALTER TABLE sync_push_receipts DROP CONSTRAINT " + constraint); }
        assertThat(push(a, List.of(operation)).get(0).path("status").asText()).isEqualTo("APPLIED");
    }
}
