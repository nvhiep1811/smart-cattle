package com.smartcattle.core_service.integration.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** GET /barns/overview: everything the "Chuồng trại" overview screen shows, in one read. */
@SpringBootTest(properties = {"spring.flyway.default-schema=barn_overview_verify",
        "spring.jpa.properties.hibernate.default_schema=barn_overview_verify",
        "spring.datasource.hikari.schema=barn_overview_verify"})
@AutoConfigureMockMvc
class BarnOverviewIntegrationTest {
    /** Business "now" is 2026-09-09 22:00 in Asia/Ho_Chi_Minh, so today is 2026-09-09. */
    @TestConfiguration
    static class BusinessTime {
        @Bean @Primary
        OperationsClock testOperationsClock() {
            return new OperationsClock(Clock.fixed(Instant.parse("2026-09-09T15:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) { }
    final List<Actor> owners = new ArrayList<>();

    @AfterEach
    void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("barn_overview_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                // work-time occupancy rows point both ways at work_tasks and the source schedules
                if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class,
                        "barn_overview_verify.work_time_slots"))) {
                    jdbc.update("update work_tasks set time_slot_id=null, execution_round_id=null where farm_id=?", a.farm());
                    for (String t : List.of("work_time_slots", "work_time_plan_history", "work_time_plans", "work_execution_rounds")) {
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                    }
                }
                for (String t : List.of("clinical_record_changes", "notifications", "notification_deliveries", "notification_events", "feed_completeness_confirmations", "batch_feed_revisions",
                        "cattle_batch_memberships", "expense_records", "operations_audit_logs", "work_task_readings", "work_task_targets", "work_task_specs", "work_tasks", "vaccination_records",
                        "vaccination_targets", "vaccination_schedules", "treatment_records", "health_case_events", "health_records", "health_cases", "medications",
                        "care_records", "care_schedules", "daily_feed_logs", "feeding_schedules", "feed_types",
                        "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "barn_overview_verify." + t))) {
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                    }
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
            }
            for (Actor a : owners) jdbc.update("delete from users where id=?", a.user());
        });
    }

    @Test
    void overviewSummarisesEveryBarnAndTheFarm() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng A - Bò vỗ béo", 10);
        String barnB = barn(a, "Chuồng B - Bò tơ", 5);
        String barnC = barn(a, "Chuồng C - Trống", 4);
        call(as(patch("/barns/" + barnC), a), Map.of("status", "INACTIVE"), 200);
        String a1 = cattle(a, "A-01", barnA), a2 = cattle(a, "A-02", barnA), a3 = cattle(a, "A-03", barnA);
        String b1 = cattle(a, "B-01", barnB);
        cattle(a, "U-02", null);
        String u1 = cattle(a, "U-01", null);

        // Window for 14 days ending 2026-09-09 starts 2026-08-27.
        health(a, a1, "2026-09-08T08:00:00", "SEVERE");
        health(a, a1, "2026-09-07T08:00:00", "MILD");
        health(a, a2, "2026-09-01T08:00:00", "MODERATE");
        health(a, a3, "2026-08-20T08:00:00", "SEVERE");   // too old
        health(a, b1, "2026-09-05T08:00:00", "MILD");     // counted, not flagged
        health(a, u1, "2026-09-06T08:00:00", "SEVERE");   // no barn: farm totals only

        // Intake weight is 200 kg on 2026-01-01 for every animal.
        growth(a, a1, "2026-09-01T08:00:00", 300);
        growth(a, a1, "2026-09-08T08:00:00", 314);
        growth(a, a2, "2026-08-25T08:00:00", 250);
        growth(a, a2, "2026-09-05T08:00:00", 261);

        care(a, Map.of("barnId", barnA), "2026-09-09T09:00:00");
        care(a, Map.of("cattleId", a1), "2026-09-09T14:00:00");
        String done = care(a, Map.of("barnId", barnA), "2026-09-09T07:00:00");
        jdbc.update("update care_schedules set status='COMPLETED' where id=?::uuid", done);
        care(a, Map.of("barnId", barnA), "2026-09-10T09:00:00");   // tomorrow
        care(a, Map.of("cattleId", b1), "2026-09-09T10:00:00");

        JsonNode o = read(a, "/barns/overview");

        assertThat(o.path("today").asText()).isEqualTo("2026-09-09");
        assertThat(o.path("healthFrom").asText()).isEqualTo("2026-08-27");
        JsonNode farm = o.path("farm");
        assertThat(farm.path("barnCount").asInt()).isEqualTo(2);
        assertThat(farm.path("capacity").asInt()).isEqualTo(15);
        assertThat(farm.path("occupancy").asInt()).isEqualTo(4);
        assertThat(farm.path("attentionSevere").asInt()).isEqualTo(2);
        assertThat(farm.path("attentionModerate").asInt()).isEqualTo(1);
        assertThat(farm.path("unassignedCount").asInt()).isEqualTo(2);
        assertThat(texts(farm.path("unassignedCodes"))).containsExactly("U-01", "U-02");
        // a1: (314-300)/7 = 2.0, a2: (261-250)/11 = 1.0
        assertThat(farm.path("dailyGainKg").decimalValue()).isEqualByComparingTo("1.50");
        assertThat(farm.path("previousDailyGainKg").isNull()).isTrue();
        JsonNode weeks = farm.path("weeklyGain");
        assertThat(weeks).hasSize(8);
        assertThat(weeks.get(7).path("weekStart").asText()).isEqualTo("2026-09-03");
        assertThat(weeks.get(7).path("dailyGainKg").decimalValue()).isEqualByComparingTo("1.50");
        assertThat(weeks.get(6).path("dailyGainKg").decimalValue()).isEqualByComparingTo("0.41");   // 100 kg over 243 days
        assertThat(weeks.get(5).path("dailyGainKg").decimalValue()).isEqualByComparingTo("0.21");   // 50 kg over 236 days
        assertThat(weeks.get(0).path("dailyGainKg").isNull()).isTrue();

        JsonNode barns = o.path("barns");
        assertThat(barns).hasSize(3);
        JsonNode first = barnById(barns, barnA);
        assertThat(first.path("name").asText()).isEqualTo("Chuồng A - Bò vỗ béo");
        assertThat(first.path("capacity").asInt()).isEqualTo(10);
        assertThat(first.path("occupancy").asInt()).isEqualTo(3);
        assertThat(texts(first.path("attention"), "code")).containsExactly("A-01", "A-02");
        assertThat(texts(first.path("attention"), "severity")).containsExactly("SEVERE", "MODERATE");
        assertThat(first.path("caseCount").asInt()).isEqualTo(3);
        assertThat(first.path("severeCaseCount").asInt()).isEqualTo(1);
        assertThat(first.path("averageWeightKg").decimalValue()).isEqualByComparingTo("258.3");   // 314, 261, intake 200
        assertThat(first.path("lastWeighedAt").asText()).isEqualTo("2026-09-08T08:00:00");
        assertThat(first.path("careDueToday").asInt()).isEqualTo(2);

        JsonNode second = barnById(barns, barnB);
        assertThat(second.path("attention")).isEmpty();
        assertThat(second.path("caseCount").asInt()).isEqualTo(1);
        assertThat(second.path("severeCaseCount").asInt()).isZero();
        assertThat(second.path("averageWeightKg").decimalValue()).isEqualByComparingTo("200.0");
        assertThat(second.path("lastWeighedAt").isNull()).isTrue();
        assertThat(second.path("careDueToday").asInt()).isEqualTo(1);

        JsonNode inactive = barnById(barns, barnC);
        assertThat(inactive.path("status").asText()).isEqualTo("INACTIVE");
        assertThat(inactive.path("occupancy").asInt()).isZero();
        assertThat(inactive.path("averageWeightKg").isNull()).isTrue();
    }

    @Test
    void overviewExcludesVoidedHealthFromAttentionAndCaseCounts() throws Exception {
        Actor a = owner();
        String pen = barn(a, "Clinical reporting", 5);
        String moderate = cattle(a, "V-01", pen);
        String mild = cattle(a, "V-02", pen);
        String unassigned = cattle(a, "V-03", null);
        health(a, moderate, "2026-09-07T08:00:00", "MODERATE");
        health(a, mild, "2026-09-07T09:00:00", "MILD");
        health(a, mild, "2026-08-20T08:00:00", "SEVERE"); // valid history outside the window
        for (String cow : List.of(moderate, mild, unassigned)) {
            String id = call(as(post("/health-records"), a), Map.of("cattleId", cow,
                    "observedAt", "2026-09-08T08:00:00", "symptoms", "Mistaken severe observation",
                    "severity", "SEVERE", "temperature", 40.5), 201).path("id").asText();
            call(as(post("/health-records/" + id + "/void"), a),
                    Map.of("expectedVersion", 0, "reason", "Observation entered in error"), 200);
            assertThat(read(a, "/health-records/" + id).path("recordStatus").asText()).isEqualTo("VOIDED");
            assertThat(read(a, "/health-records/" + id + "/corrections").path("items")).hasSize(1);
        }

        JsonNode overview = read(a, "/barns/overview");
        JsonNode summary = barnById(overview.path("barns"), pen);
        assertThat(texts(summary.path("attention"), "code")).containsExactly("V-01");
        assertThat(texts(summary.path("attention"), "severity")).containsExactly("MODERATE");
        assertThat(summary.path("caseCount").asInt()).isEqualTo(2);
        assertThat(summary.path("severeCaseCount").asInt()).isZero();
        assertThat(summary.path("occupancy").asInt()).isEqualTo(2);
        assertThat(overview.path("farm").path("attentionSevere").asInt()).isZero();
        assertThat(overview.path("farm").path("attentionModerate").asInt()).isEqualTo(1);
        assertThat(overview.path("farm").path("unassignedCount").asInt()).isEqualTo(1);
    }

    @Test
    void workersReadItOtherFarmsCannotAndTheWindowIsBounded() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        Actor stranger = owner();
        barn(a, "Chuồng A", 5);

        assertThat(read(w, "/barns/overview").path("barns")).hasSize(1);
        call(get("/barns/overview").header("Authorization", "Bearer " + stranger.token()).header("X-Farm-Id", a.farm()), null, 403);
        call(as(get("/barns/overview?days=0"), a), null, 400);
        call(as(get("/barns/overview?days=91"), a), null, 400);
        assertThat(read(a, "/barns/overview?days=7").path("healthFrom").asText()).isEqualTo("2026-09-03");
    }

    @Test
    void overviewCountsRealWorkTasksAndPendingUrgentCases() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng A", 6);
        String barnB = barn(a, "Chuồng B", 6);
        String a1 = cattle(a, "WT-01", barnA);
        String a2 = cattle(a, "WT-02", barnA);

        UUID batchId = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches (id, farm_id, name, start_date, status) VALUES (?, ?, ?, '2026-09-01', 'ACTIVE')",
                batchId, a.farm(), "Lô test");
        jdbc.update("UPDATE cattle SET production_batch_id = ? WHERE id IN (?::uuid, ?::uuid)", batchId, a1, a2);

        UUID membershipId = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id = ? AND user_id = ? LIMIT 1",
                UUID.class, a.farm(), a.user());

        // 1. Lot-scoped task with BOTH production_batch_id and 2 work_task_targets in barnA -> must count ONCE (not 3).
        UUID tLot = UUID.randomUUID();
        jdbc.update("INSERT INTO work_tasks (id, farm_id, title, scheduled_at, due_at, assigned_membership_id, status, priority, created_by) VALUES (?, ?, 'Kiểm tra đàn', '2026-09-09 08:00:00', '2026-09-09 09:00:00', ?, 'PLANNED', 'NORMAL', ?)",
                tLot, a.farm(), membershipId, a.user());
        jdbc.update("INSERT INTO work_task_specs (work_task_id, farm_id, task_type, review_level, production_batch_id, plan_date) VALUES (?, ?, 'herdcheck', 'auto', ?, '2026-09-09')",
                tLot, a.farm(), batchId);
        jdbc.update("INSERT INTO work_task_targets (farm_id, work_task_id, cattle_id, position) VALUES (?, ?, ?::uuid, 1), (?, ?, ?::uuid, 2)",
                a.farm(), tLot, a1, a.farm(), tLot, a2);

        // 2. Standalone IN_PROGRESS task targeting cow a1 -> +1 for barnA (total 2).
        UUID tCow = UUID.randomUUID();
        jdbc.update("INSERT INTO work_tasks (id, farm_id, title, scheduled_at, due_at, assigned_membership_id, status, priority, created_by) VALUES (?, ?, 'Cân bò', '2026-09-09 10:00:00', '2026-09-09 11:00:00', ?, 'IN_PROGRESS', 'NORMAL', ?)",
                tCow, a.farm(), membershipId, a.user());
        jdbc.update("INSERT INTO work_task_targets (farm_id, work_task_id, cattle_id, position) VALUES (?, ?, ?::uuid, 1)",
                a.farm(), tCow, a1);

        // 3. COMPLETED and CANCELLED tasks today for the same lot -> excluded.
        UUID tDone = UUID.randomUUID();
        jdbc.update("INSERT INTO work_tasks (id, farm_id, title, scheduled_at, due_at, assigned_membership_id, status, progress_percent, priority, created_by) VALUES (?, ?, 'Cho ăn sáng', '2026-09-09 06:00:00', '2026-09-09 07:00:00', ?, 'COMPLETED', 100, 'NORMAL', ?)",
                tDone, a.farm(), membershipId, a.user());
        jdbc.update("INSERT INTO work_task_specs (work_task_id, farm_id, task_type, review_level, production_batch_id, plan_date) VALUES (?, ?, 'feed', 'auto', ?, '2026-09-09')",
                tDone, a.farm(), batchId);

        UUID tCancelled = UUID.randomUUID();
        jdbc.update("INSERT INTO work_tasks (id, farm_id, title, scheduled_at, due_at, assigned_membership_id, status, priority, created_by) VALUES (?, ?, 'Tiêm phòng', '2026-09-09 15:00:00', '2026-09-09 16:00:00', ?, 'CANCELLED', 'NORMAL', ?)",
                tCancelled, a.farm(), membershipId, a.user());
        jdbc.update("INSERT INTO work_task_targets (farm_id, work_task_id, cattle_id, position) VALUES (?, ?, ?::uuid, 1)",
                a.farm(), tCancelled, a1);

        // 4. Move task targeting barnB via to_barn_id -> 1 for barnB.
        UUID tMove = UUID.randomUUID();
        jdbc.update("INSERT INTO work_tasks (id, farm_id, title, scheduled_at, due_at, assigned_membership_id, status, priority, created_by) VALUES (?, ?, 'Chuyển chuồng', '2026-09-09 14:00:00', '2026-09-09 15:00:00', ?, 'PLANNED', 'NORMAL', ?)",
                tMove, a.farm(), membershipId, a.user());
        jdbc.update("INSERT INTO work_task_specs (work_task_id, farm_id, task_type, review_level, to_barn_id) VALUES (?, ?, 'move', 'auto', ?::uuid)",
                tMove, a.farm(), barnB);

        // 5. Pending urgent reading on open SUSPECTED health case (no health_records yet) -> counted in both attention & caseCount.
        UUID caseId = UUID.randomUUID();
        jdbc.update("INSERT INTO health_cases (id, farm_id, cattle_id, status, source, severity, opened_at) VALUES (?, ?, ?::uuid, 'SUSPECTED', 'WORKER', 'SEVERE', '2026-09-09 09:00:00')",
                caseId, a.farm(), a2);
        jdbc.update("INSERT INTO work_task_readings (work_task_id, farm_id, cattle_id, temperature, weight_kg, measured_at, state, urgency, healthy, signals, case_id) VALUES (?, ?, ?::uuid, 40.6, 205.0, '2026-09-09 09:05:00', 'PENDING', 'URGENT', false, '[\"FEVER\"]'::jsonb, ?)",
                tLot, a.farm(), a2, caseId);

        JsonNode overview = read(a, "/barns/overview");
        JsonNode first = barnById(overview.path("barns"), barnA);
        JsonNode second = barnById(overview.path("barns"), barnB);

        assertThat(first.path("careDueToday").asInt()).isEqualTo(2);
        assertThat(second.path("careDueToday").asInt()).isEqualTo(1);
        assertThat(first.path("caseCount").asInt()).isEqualTo(1);
        assertThat(first.path("severeCaseCount").asInt()).isEqualTo(1);
        assertThat(first.path("attention")).hasSize(1);
        assertThat(first.path("attention").get(0).path("code").asText()).isEqualTo("WT-02");
        assertThat(first.path("attention").get(0).path("awaiting").asBoolean()).isTrue();
    }

    // ---------------------------------------------------------------- helpers

    Actor owner() throws Exception {
        String n = "barnov_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()));
        owners.add(a);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user());
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm()).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }

    JsonNode read(Actor a, String path) throws Exception { return call(as(get(path), a), null, 200); }

    String barn(Actor a, String name, int capacity) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "capacity", capacity), 201).path("id").asText();
    }

    String cattle(Actor a, String code, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", code, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        if (barn != null) c.put("barnId", barn);
        return call(as(post("/cattle"), a), c, 201).path("id").asText();
    }

    void health(Actor a, String cattle, String at, String severity) throws Exception {
        call(as(post("/health-records"), a), Map.of("cattleId", cattle, "observedAt", at, "symptoms", "Observed", "severity", severity), 201);
    }

    void growth(Actor a, String cattle, String at, int kg) throws Exception {
        call(as(post("/cattle/" + cattle + "/growth-records"), a), Map.of("measuredAt", at, "weightKg", kg), 201);
    }

    String care(Actor a, Map<String, String> target, String at) throws Exception {
        var body = new HashMap<String, Object>(target);
        body.put("taskContent", "Kiểm tra máng uống");
        body.put("scheduledAt", at);
        body.put("priority", "NORMAL");
        body.put("durationMinutes", 30);
        return call(as(post("/care-schedules"), a), body, 201).path("id").asText();
    }

    static JsonNode barnById(JsonNode barns, String id) {
        for (JsonNode b : barns) if (b.path("id").asText().equals(id)) return b;
        throw new AssertionError("barn " + id + " missing");
    }

    static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.path(field).asText()));
        return out;
    }
}
