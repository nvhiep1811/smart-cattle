package com.smartcattle.core_service.integration.operations.fcr;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture.Actor;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end verification of B1-B7: feed log provenance, lot feed-log read API, task-driven FCR feed
 * completeness, lot-wide confirmation, price jump guard + audited batch reprice, and server-side weigh rounds.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FcrFeedRecordsIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired private JdbcTemplate jdbc;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor a) {
        return request.header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; });
    }

    private JsonNode postJson(Actor a, String route, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(post(route), a).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode patchJson(Actor a, String route, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(patch(route), a).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode getJson(Actor a, String route, Map<String, String> params, int expected) throws Exception {
        var req = as(get(route), a);
        for (var e : params.entrySet()) req = req.param(e.getKey(), e.getValue());
        return json.readTree(mvc.perform(req).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString());
    }

    private UUID createLot(Actor a, String startDate) throws Exception {
        return UUID.fromString(postJson(a, "/production-batches",
                Map.of("name", "Lot " + UUID.randomUUID().toString().substring(0, 6), "startDate", startDate), 201)
                .path("data").path("id").asString());
    }

    private String createCow(Actor a, UUID lot, String entryDate, int kg) throws Exception {
        var body = new HashMap<String, Object>(Map.of(
                "code", "F" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", entryDate,
                "purchasePrice", 1000, "initialWeightKg", kg, "initialHealthStatus", "HEALTHY"));
        body.put("productionBatchId", lot);
        return postJson(a, "/cattle", body, 201).path("data").path("id").asString();
    }

    private void weigh(Actor a, String cow, String at, int kg) throws Exception {
        postJson(a, "/cattle/" + cow + "/growth-records", Map.of("measuredAt", at, "weightKg", kg), 201);
    }

    @Test
    void b3AndB5_feedLogsShowWindowSplitTotalsAndLotWideConfirmationCoversShorterWindows() throws Exception {
        Actor owner = owner();
        Actor otherFarm = owner();
        UUID lot = createLot(owner, "2026-08-01");
        String cow = createCow(owner, lot, "2026-08-01", 300);
        weigh(owner, cow, "2026-08-10T08:00:00", 315);

        String feedType = postJson(owner, "/feed-types",
                Map.of("name", "Cam bo " + UUID.randomUUID(), "unit", "bao", "kgPerUnit", 25, "referencePrice", 312500),
                201).path("data").path("id").asString();

        // Two logs inside [2026-08-01, 2026-08-10), one log after `to` (on 2026-08-10 06:59).
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 4,
                "fedAt", "2026-08-03T06:30:00", "note", "Morning manual"), 201);
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 5,
                "fedAt", "2026-08-05T16:30:00", "note", "Afternoon manual"), 201);
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 4,
                "fedAt", "2026-08-10T06:59:00", "note", "Today after FCR window"), 201);

        // B3: `to` is a real upper bound of the listed rows...
        JsonNode bounded = getJson(owner, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00"), 200).path("data");
        assertThat(bounded.path("items")).hasSize(2);
        // ...and the FCR period (fcrFrom/fcrTo) only marks which listed rows the ratio counts.
        JsonNode logs = getJson(owner, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-11T00:00:00",
                        "fcrFrom", "2026-08-01T00:00:00", "fcrTo", "2026-08-10T00:00:00"), 200).path("data");
        assertThat(logs.path("fcrTo").asString()).startsWith("2026-08-10T00:00");
        assertThat(logs.path("items")).hasSize(3);
        assertThat(logs.path("items").get(0).path("inFcrWindow").asBoolean()).isFalse();
        assertThat(logs.path("items").get(0).path("meal").asString()).isEqualTo("MORNING");
        assertThat(logs.path("items").get(1).path("inFcrWindow").asBoolean()).isTrue();
        assertThat(logs.path("items").get(1).path("meal").asString()).isEqualTo("AFTERNOON");
        assertThat(logs.path("items").get(1).path("source").asString()).isEqualTo("MANUAL");
        assertThat(logs.path("totals")).hasSize(1);
        assertThat(logs.path("totals").get(0).path("totalQuantityKg").decimalValue()).isEqualByComparingTo("225");
        assertThat(logs.path("totals").get(0).path("medianUnitPrice").decimalValue()).isEqualByComparingTo("312500");

        // Cross-farm BOLA check
        getJson(otherFarm, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00"), 404);

        // B5: confirm lot-wide [2026-08-01, 2026-08-15) -> satisfies shorter window [2026-08-01, 2026-08-10)
        postJson(owner, "/production-batches/" + lot + "/feed-completeness-confirmations",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-15T00:00:00", "confirmed", true), 201);
        JsonNode fcrOk = getJson(owner, "/production-batches/" + lot + "/fattening",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00"), 200).path("data");
        assertThat(fcrOk.path("fcr").path("reasons")).isEmpty();
        assertThat(fcrOk.path("fcr").path("fcr").decimalValue()).isEqualByComparingTo("15.000000");

        // Adding a new log inside [2026-08-01, 2026-08-15) invalidates the lot-wide confirmation.
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 1,
                "fedAt", "2026-08-06T07:00:00", "note", "Late added"), 201);
        JsonNode fcrAfterChange = getJson(owner, "/production-batches/" + lot + "/fattening",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00"), 200).path("data");
        assertThat(fcrAfterChange.path("fcr").path("reasons").toString()).contains("FEED_NOT_CONFIRMED");
    }

    @Test
    void b4_feedTasksDriveCompletenessWithoutManualConfirmation() throws Exception {
        Actor owner = owner();
        UUID lot = createLot(owner, "2026-08-01");
        String cow = createCow(owner, lot, "2026-08-01", 300);
        weigh(owner, cow, "2026-08-05T08:00:00", 310);

        String feedType = postJson(owner, "/feed-types",
                Map.of("name", "Task feed " + UUID.randomUUID(), "unit", "bao", "kgPerUnit", 25, "referencePrice", 300000),
                201).path("data").path("id").asString();
        UUID membershipId = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id = ? AND user_id = ? LIMIT 1",
                UUID.class, owner.farm(), owner.user());

        // Insert 2 feed work tasks inside [2026-08-01, 2026-08-05): one ACCEPTED with linked log, one OPEN.
        UUID doneTask = UUID.randomUUID();
        UUID openTask = UUID.randomUUID();
        UUID cancelledTask = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id, farm_id, scheduled_at, due_at, priority, assigned_membership_id, status, created_by, title, progress_percent)
                VALUES (?, ?, '2026-08-02 06:00:00', '2026-08-02 07:00:00', 'NORMAL', ?, 'COMPLETED', ?, 'Cho an sang', 100),
                       (?, ?, '2026-08-03 16:00:00', '2026-08-03 17:00:00', 'NORMAL', ?, 'PLANNED', ?, 'Cho an chieu', 0),
                       (?, ?, '2026-08-04 06:00:00', '2026-08-04 07:00:00', 'NORMAL', ?, 'CANCELLED', ?, 'Nhin an can bo', 0)
                """, doneTask, owner.farm(), membershipId, owner.user(),
                openTask, owner.farm(), membershipId, owner.user(),
                cancelledTask, owner.farm(), membershipId, owner.user());
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id, farm_id, task_type, review_level, production_batch_id, plan_slot, review_state, handed_in_by, handed_in_at)
                VALUES (?, ?, 'feed', 'light', ?, '06:00|Cho an sang', 'ACCEPTED', ?, '2026-08-02 06:30:00'),
                       (?, ?, 'feed', 'light', ?, '16:00|Cho an chieu', 'OPEN', NULL, NULL),
                       (?, ?, 'feed', 'light', ?, '06:00|Cho an sang', 'OPEN', NULL, NULL)
                """, doneTask, owner.farm(), lot, owner.user(),
                openTask, owner.farm(), lot,
                cancelledTask, owner.farm(), lot);
        jdbc.update("""
                INSERT INTO daily_feed_logs(id, farm_id, production_batch_id, feed_type_id, fed_at, quantity, unit, unit_price, quantity_kg, cost_amount, status, created_by, work_task_id, fed_by)
                VALUES (?, ?, ?, ?, '2026-08-02 06:30:00', 4, 'bao', 300000, 100, 1200000, 'ACTIVE', ?, ?, ?)
                """, UUID.randomUUID(), owner.farm(), lot, UUID.fromString(feedType), owner.user(), doneTask, owner.user());

        // Three accepted feedings without a plan-linked log:
        //  - nothingPoured: 0 bags reported, so by design no log -> complete, not "missing";
        //  - released: its plan item was handed out again (spec lot cleared) but its log keeps the lot -> complete;
        //  - lost: 4 bags reported and no log -> MISSING_LOG.
        UUID nothingPoured = UUID.randomUUID();
        UUID released = UUID.randomUUID();
        UUID lost = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id, farm_id, scheduled_at, due_at, priority, assigned_membership_id, status, created_by, title, progress_percent)
                VALUES (?, ?, '2026-08-02 16:00:00', '2026-08-02 17:00:00', 'NORMAL', ?, 'COMPLETED', ?, 'Cho an chieu', 100),
                       (?, ?, '2026-08-03 06:00:00', '2026-08-03 07:00:00', 'NORMAL', ?, 'COMPLETED', ?, 'Cho an sang', 100),
                       (?, ?, '2026-08-04 16:00:00', '2026-08-04 17:00:00', 'NORMAL', ?, 'COMPLETED', ?, 'Cho an chieu', 100)
                """, nothingPoured, owner.farm(), membershipId, owner.user(),
                released, owner.farm(), membershipId, owner.user(),
                lost, owner.farm(), membershipId, owner.user());
        String evidence = "[{\"kind\":\"cam\"},{\"kind\":\"trough\"},{\"kind\":\"num\"},{\"kind\":\"cam\"}]";
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id, farm_id, task_type, review_level, production_batch_id, plan_slot,
                                            review_state, handed_in_by, handed_in_at, evidence, submitted)
                VALUES (?, ?, 'feed', 'light', ?, '16:00|Cho an chieu', 'ACCEPTED', ?, '2026-08-02 16:30:00', ?::jsonb,
                        '[{"index":1,"value":"LEFT"},{"index":2,"value":0}]'::jsonb),
                       (?, ?, 'feed', 'light', NULL, NULL, 'ACCEPTED', ?, '2026-08-03 06:30:00', ?::jsonb,
                        '[{"index":1,"value":"EMPTY"},{"index":2,"value":2}]'::jsonb),
                       (?, ?, 'feed', 'light', ?, '16:00|Cho an chieu', 'ACCEPTED', ?, '2026-08-04 16:30:00', ?::jsonb,
                        '[{"index":1,"value":"EMPTY"},{"index":2,"value":4}]'::jsonb)
                """, nothingPoured, owner.farm(), lot, owner.user(), evidence,
                released, owner.farm(), owner.user(), evidence,
                lost, owner.farm(), lot, owner.user(), evidence);
        jdbc.update("""
                INSERT INTO daily_feed_logs(id, farm_id, production_batch_id, feed_type_id, fed_at, quantity, unit, unit_price, quantity_kg, cost_amount, status, created_by, work_task_id, fed_by)
                VALUES (?, ?, ?, ?, '2026-08-03 06:30:00', 2, 'bao', 300000, 50, 600000, 'ACTIVE', ?, ?, ?)
                """, UUID.randomUUID(), owner.farm(), lot, UUID.fromString(feedType), owner.user(), released, owner.user());

        // Expect FEED_TASKS_OPEN with the open task (its time passed: LATE) and the lost feeding; NO FEED_NOT_CONFIRMED.
        JsonNode summary = getJson(owner, "/production-batches/" + lot + "/fattening",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-05T00:00:00"), 200).path("data");
        assertThat(summary.path("fcr").path("reasons").toString()).contains("FEED_TASKS_OPEN");
        assertThat(summary.path("fcr").path("reasons").toString()).doesNotContain("FEED_NOT_CONFIRMED");
        JsonNode open = summary.path("fcrBasis").path("openFeedTasks");
        assertThat(open).hasSize(2);
        assertThat(open.get(0).path("workTaskId").asString()).isEqualTo(openTask.toString());
        assertThat(open.get(0).path("state").asString()).isEqualTo("LATE");
        assertThat(open.get(1).path("workTaskId").asString()).isEqualTo(lost.toString());
        assertThat(open.get(1).path("state").asString()).isEqualTo("MISSING_LOG");

        // Cancel the open task and book the lost feeding -> FCR computes without any manual confirmation.
        jdbc.update("UPDATE work_tasks SET status = 'CANCELLED' WHERE id = ?", openTask);
        jdbc.update("""
                INSERT INTO daily_feed_logs(id, farm_id, production_batch_id, feed_type_id, fed_at, quantity, unit, unit_price, quantity_kg, cost_amount, status, created_by, work_task_id, fed_by)
                VALUES (?, ?, ?, ?, '2026-08-04 16:30:00', 4, 'bao', 300000, 100, 1200000, 'ACTIVE', ?, ?, ?)
                """, UUID.randomUUID(), owner.farm(), lot, UUID.fromString(feedType), owner.user(), lost, owner.user());
        JsonNode clean = getJson(owner, "/production-batches/" + lot + "/fattening",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-05T00:00:00"), 200).path("data");
        assertThat(clean.path("fcr").path("reasons")).isEmpty();
        // (100 + 50 + 100) kg feed / 10 kg gain.
        assertThat(clean.path("fcr").path("fcr").decimalValue()).isEqualByComparingTo("25.000000");
    }

    @Test
    void b1_backfillLinksOldTaskLogsToTheirTaskAndWorkerAndManualLogsToTheirAuthor() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID lot = createLot(owner, "2026-08-01");
        String feedType = postJson(owner, "/feed-types",
                Map.of("name", "Old feed " + UUID.randomUUID(), "unit", "bao", "kgPerUnit", 25, "referencePrice", 300000),
                201).path("data").path("id").asString();
        UUID task = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id, farm_id, scheduled_at, due_at, priority, assigned_membership_id, status, created_by, title, progress_percent)
                VALUES (?, ?, '2026-08-02 06:00:00', '2026-08-02 07:00:00', 'NORMAL', ?, 'COMPLETED', ?, 'Cho an sang', 100)
                """, task, owner.farm(), worker.membership(), owner.user());
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id, farm_id, task_type, review_level, production_batch_id, plan_slot, review_state, handed_in_by, handed_in_at)
                VALUES (?, ?, 'feed', 'light', ?, '06:00|Cho an sang', 'ACCEPTED', ?, '2026-08-02 06:40:00')
                """, task, owner.farm(), lot, worker.user());
        // As booked before V246: approved by the owner, no task link, no feeder.
        UUID taskLog = UUID.randomUUID();
        UUID manualLog = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO daily_feed_logs(id, farm_id, production_batch_id, feed_type_id, fed_at, quantity, unit, unit_price, quantity_kg, cost_amount, status, created_by, note)
                VALUES (?, ?, ?, ?, '2026-08-02 06:40:00', 4, 'bao', 300000, 100, 1200000, 'ACTIVE', ?, 'Việc cho ăn đã duyệt: 4 bao'),
                       (?, ?, ?, ?, '2026-08-02 16:00:00', 3, 'bao', 300000, 75, 900000, 'ACTIVE', ?, 'Tự ghi')
                """, taskLog, owner.farm(), lot, UUID.fromString(feedType), owner.user(),
                manualLog, owner.farm(), lot, UUID.fromString(feedType), owner.user());

        jdbc.execute(backfillBlock());

        var linked = jdbc.queryForMap("SELECT work_task_id, fed_by, created_by FROM daily_feed_logs WHERE id = ?", taskLog);
        assertThat(linked.get("work_task_id")).isEqualTo(task);
        assertThat(linked.get("fed_by")).isEqualTo(worker.user());
        assertThat(linked.get("created_by")).isEqualTo(owner.user());
        var manual = jdbc.queryForMap("SELECT work_task_id, fed_by FROM daily_feed_logs WHERE id = ?", manualLog);
        assertThat(manual.get("work_task_id")).isNull();
        assertThat(manual.get("fed_by")).isEqualTo(owner.user());

        // The feed-log read names the worker as feeder and the task as source.
        JsonNode item = getJson(owner, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-03T00:00:00"), 200).path("data").path("items").get(1);
        assertThat(item.path("source").asString()).isEqualTo("TASK");
        assertThat(item.path("workTaskId").asString()).isEqualTo(task.toString());
    }

    /** The backfill block of V246, re-run on rows written the pre-V246 way (the migration ran on an empty schema). */
    private static String backfillBlock() throws Exception {
        String sql;
        try (var in = FcrFeedRecordsIntegrationTest.class.getResourceAsStream("/db/migration/V246__daily_feed_logs_provenance.sql")) {
            sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        int start = sql.indexOf("DO $$");
        int end = sql.indexOf("$$;", start + 5);
        return sql.substring(start, end + 2);
    }

    @Test
    void b6_priceGuardAllowsNormalSwingsBlocksTyposAndRepricesLogsSafely() throws Exception {
        Actor owner = owner();
        UUID lot = createLot(owner, "2026-08-01");
        String feedType = postJson(owner, "/feed-types",
                Map.of("name", "Market feed " + UUID.randomUUID(), "unit", "bao", "kgPerUnit", 25, "referencePrice", 312500),
                201).path("data").path("id").asString();

        // Normal market swings (+15% up, then -15% down) succeed smoothly without confirmation.
        patchJson(owner, "/feed-types/" + feedType, Map.of("referencePrice", 360000), 200);
        patchJson(owner, "/feed-types/" + feedType, Map.of("referencePrice", 312500), 200);

        // Typo (> 3x jump) is refused with 409 PRICE_JUMP_UNCONFIRMED.
        JsonNode refused = patchJson(owner, "/feed-types/" + feedType, Map.of("referencePrice", 3127888), 409);
        assertThat(refused.path("code").asString()).isEqualTo("PRICE_JUMP_UNCONFIRMED");

        // Explicit confirmPriceJump: true allows saving the price.
        patchJson(owner, "/feed-types/" + feedType,
                Map.of("referencePrice", 3127888, "confirmPriceJump", true), 200);

        // Book 2 feed logs at the typo price, then reprice them via POST /feed-types/{id}/reprice-logs.
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 4,
                "fedAt", "2026-08-02T07:00:00"), 201);
        postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 4,
                "fedAt", "2026-08-03T07:00:00"), 201);

        // A reason has to say why ("ok" is not a reason).
        postJson(owner, "/feed-types/" + feedType + "/reprice-logs", Map.of(
                "from", "2026-08-02T00:00:00", "to", "2026-08-04T00:00:00",
                "unitPrice", 312500, "reason", "ok", "productionBatchId", lot), 400);

        JsonNode repriced = postJson(owner, "/feed-types/" + feedType + "/reprice-logs", Map.of(
                "from", "2026-08-02T00:00:00",
                "to", "2026-08-04T00:00:00",
                "unitPrice", 312500,
                "reason", "Fix extra digit typo",
                "productionBatchId", lot), 200).path("data");
        assertThat(repriced.path("replacedCount").asInt()).isEqualTo(2);
        assertThat(repriced.path("oldTotalCost").decimalValue()).isEqualByComparingTo("25023104");
        assertThat(repriced.path("newTotalCost").decimalValue()).isEqualByComparingTo("2500000");

        // Active logs now carry 312500; the voided predecessors stay for audit but are listed only on request.
        JsonNode logs = getJson(owner, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-05T00:00:00"), 200).path("data");
        assertThat(logs.path("items")).hasSize(2);
        assertThat(logs.path("items").findValuesAsString("status")).containsOnly("ACTIVE");
        assertThat(logs.path("totals").get(0).path("totalCost").decimalValue()).isEqualByComparingTo("2500000");
        assertThat(logs.path("totals").get(0).path("totalQuantity").decimalValue()).isEqualByComparingTo(BigDecimal.valueOf(8));
        JsonNode audit = getJson(owner, "/production-batches/" + lot + "/feed-logs",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-05T00:00:00", "includeVoided", "true"), 200).path("data");
        assertThat(audit.path("items")).hasSize(4); // 2 active + 2 voided

        // The catalog price is corrected too, so the next feeding is booked at the right price.
        assertThat(jdbc.queryForObject("SELECT reference_price FROM feed_types WHERE id = ?", BigDecimal.class,
                UUID.fromString(feedType))).isEqualByComparingTo("312500");
        JsonNode next = postJson(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", lot, "feedTypeId", feedType, "actualQuantity", 1,
                "fedAt", "2026-08-04T07:00:00"), 201).path("data");
        assertThat(next.path("unitPrice").decimalValue()).isEqualByComparingTo("312500");
    }

    @Test
    void c1_aClosedPeriodKeepsItsNumbersShowsWhatCameLaterAndClosesAgain() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID lot = createLot(owner, "2026-08-01");
        String cow = createCow(owner, lot, "2026-08-01", 300);
        weigh(owner, cow, "2026-08-10T08:00:00", 315);
        String feedType = postJson(owner, "/feed-types",
                Map.of("name", "Close feed " + UUID.randomUUID(), "unit", "bao", "kgPerUnit", 25, "referencePrice", 300000),
                201).path("data").path("id").asString();
        postJson(owner, "/daily-feed-logs", Map.of("productionBatchId", lot, "feedTypeId", feedType,
                "actualQuantity", 4, "fedAt", "2026-08-03T06:30:00"), 201);
        Map<String, Object> period = Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00");
        Map<String, String> window = Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00");

        // Not computable yet (manual feed not confirmed): nothing to close.
        postJson(owner, "/production-batches/" + lot + "/fcr-closes", period, 409);
        postJson(owner, "/production-batches/" + lot + "/feed-completeness-confirmations",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-15T00:00:00", "confirmed", true), 201);
        // Owner only.
        postJson(worker, "/production-batches/" + lot + "/fcr-closes", period, 403);

        JsonNode closed = postJson(owner, "/production-batches/" + lot + "/fcr-closes",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-10T00:00:00", "note", "Đợt cân 10/08"), 201).path("data");
        assertThat(closed.path("fcr").decimalValue()).isEqualByComparingTo("6.666667");
        assertThat(closed.path("totalFeedKg").decimalValue()).isEqualByComparingTo("100");
        assertThat(closed.path("feedCost").decimalValue()).isEqualByComparingTo("1200000");
        JsonNode summary = getJson(owner, "/production-batches/" + lot + "/fattening", window, 200).path("data");
        assertThat(summary.path("closed").path("id").asString()).isEqualTo(closed.path("id").asString());
        assertThat(summary.path("lateChanges")).isEmpty();

        // A feeding of the period arrives after the close (a phone without signal): shown, the snapshot kept.
        postJson(owner, "/daily-feed-logs", Map.of("productionBatchId", lot, "feedTypeId", feedType,
                "actualQuantity", 2, "fedAt", "2026-08-05T16:30:00"), 201);
        JsonNode after = getJson(owner, "/production-batches/" + lot + "/fattening", window, 200).path("data");
        assertThat(after.path("closed").path("fcr").decimalValue()).isEqualByComparingTo("6.666667");
        assertThat(after.path("lateChanges")).hasSize(1);
        assertThat(after.path("lateChanges").get(0).path("kind").asString()).isEqualTo("ADDED");
        assertThat(after.path("lateChanges").get(0).path("quantityKg").decimalValue()).isEqualByComparingTo("50");

        // Confirmed again and closed again: the new numbers stand, the old close stays as superseded.
        postJson(owner, "/production-batches/" + lot + "/feed-completeness-confirmations",
                Map.of("from", "2026-08-01T00:00:00", "to", "2026-08-15T00:00:00", "confirmed", true), 201);
        JsonNode again = postJson(owner, "/production-batches/" + lot + "/fcr-closes", period, 201).path("data");
        assertThat(again.path("fcr").decimalValue()).isEqualByComparingTo("10.000000");
        JsonNode now = getJson(owner, "/production-batches/" + lot + "/fattening", window, 200).path("data");
        assertThat(now.path("closed").path("id").asString()).isEqualTo(again.path("id").asString());
        assertThat(now.path("lateChanges")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fcr_period_closes WHERE production_batch_id=? AND status='SUPERSEDED'",
                Integer.class, lot)).isEqualTo(1);
    }

    @Test
    void b7_weighRoundsReturnsDaysMeeting80PercentThresholdNewestFirst() throws Exception {
        Actor owner = owner();
        UUID lot = createLot(owner, "2026-08-01");
        String c1 = createCow(owner, lot, "2026-08-01", 300);
        String c2 = createCow(owner, lot, "2026-08-01", 305);
        String c3 = createCow(owner, lot, "2026-08-01", 310);
        String c4 = createCow(owner, lot, "2026-08-01", 295);
        String c5 = createCow(owner, lot, "2026-08-01", 302);

        // Day 2026-08-05: only 2/5 weighed (40% < 80%) -> NOT a round.
        weigh(owner, c1, "2026-08-05T08:00:00", 306);
        weigh(owner, c2, "2026-08-05T08:05:00", 311);

        // Day 2026-08-10: 4/5 weighed (80% >= 80%) -> IS a round!
        weigh(owner, c1, "2026-08-10T08:00:00", 312);
        weigh(owner, c2, "2026-08-10T08:05:00", 318);
        weigh(owner, c3, "2026-08-10T08:10:00", 322);
        weigh(owner, c4, "2026-08-10T08:15:00", 308);
        assertThat(c5).isNotBlank();

        JsonNode rounds = getJson(owner, "/production-batches/" + lot + "/weigh-rounds", Map.of(), 200).path("data");
        assertThat(rounds).hasSize(2);
        assertThat(rounds.get(0).path("date").asString()).isEqualTo("2026-08-10");
        assertThat(rounds.get(0).path("weighedCount").asInt()).isEqualTo(4);
        assertThat(rounds.get(0).path("presentCount").asInt()).isEqualTo(5);
        assertThat(rounds.get(0).path("intakeDay").asBoolean()).isFalse();
        assertThat(rounds.get(1).path("date").asString()).isEqualTo("2026-08-01");
        assertThat(rounds.get(1).path("intakeDay").asBoolean()).isTrue();
    }
}
