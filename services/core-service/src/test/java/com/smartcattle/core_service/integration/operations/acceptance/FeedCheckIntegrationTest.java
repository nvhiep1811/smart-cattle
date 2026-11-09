package com.smartcattle.core_service.integration.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The server's checks of a handed-in feeding: bags (open bags + taken - poured), the lot's ration, reused photos and
 * the pace between the trough photos. All pass: an automatic feeding passes and its open bags stay in the barn. One
 * fails: the feeding is suspect, waits for the owner and the owner is told at once; the worker never sees the checks.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=feed_check_verify",
        "spring.jpa.properties.hibernate.default_schema=feed_check_verify", "spring.datasource.hikari.schema=feed_check_verify",
        "app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824", "operations.review.random-check-rate=0"})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
class FeedCheckIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired OperationsClock clock;
    @Autowired AttachmentProcessingService processing;
    @Autowired AttachmentStorageFixture.FakeStorage storage;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    record Actor(String token, UUID farm, UUID user, UUID member) { }
    final List<Actor> actors = new ArrayList<>();

    @BeforeEach void reset() { storage.reset(); scanner.reset(); validation.unavailable = false; }

    @Test
    void anHonestFeedingPassesAndLeavesItsOpenBagInTheBarn() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        // 5 head x 5 kg = 25 kg: one bag.
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");

        start(a, task);
        // The worker sees the ration in bags.
        assertThat(call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0).path("rationBags").decimalValue())
                .isEqualByComparingTo("1");
        evidence(mai, task, 0, 2);
        UUID before = photo(mai, task, 0x336633);
        bind(mai, task, 1, before);
        evidence(mai, task, 2, 1);
        bind(mai, task, 3, photo(mai, task, 0x88aa44));
        // The trough before was photographed five minutes earlier.
        jdbc.update("update attachments set created_at=created_at - interval '5 minutes' where id=?", before);

        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("ACCEPTED");
        assertThat(in.has("checks")).isFalse();
        assertThat(jdbc.queryForObject("select open_bags from barn_feed_bags where farm_id=? and barn_id=?", BigDecimal.class,
                a.farm(), lot.barn())).isEqualByComparingTo("1");
        JsonNode done = call(as(get("/work-task-reviews?state=ACCEPTED"), a), null, 200).get(0);
        assertThat(done.path("suspect").asBoolean()).isFalse();
        assertThat(done.path("checks").findValuesAsText("result")).containsOnly("PASS");
        assertThat(done.path("checks").findValuesAsText("key")).containsExactly("BAGS", "RATION", "PHOTO_REUSE", "PACE");
        // The feeding is in the lot's feed log (25 kg of a feed counted in kg), which draws the store down.
        var log = jdbc.queryForMap("select quantity, quantity_kg, production_batch_id, status from daily_feed_logs where farm_id=?", a.farm());
        assertThat((BigDecimal) log.get("quantity")).isEqualByComparingTo("25");
        assertThat(log.get("production_batch_id")).isEqualTo(lot.id());
        assertThat(log.get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void pouringOffTheRationNeedsAReasonTheOwnerReads() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");

        start(a, task);
        evidence(mai, task, 0, 2);
        UUID before = photo(mai, task, 0x336633);
        bind(mai, task, 1, before);
        evidence(mai, task, 2, 1.5);
        bind(mai, task, 3, photo(mai, task, 0x88aa44));
        jdbc.update("update attachments set created_at=created_at - interval '5 minutes' where id=?", before);

        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 400);
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of("note", "Thêm nửa bao cho bê yếu"), 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode waiting = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0);
        assertThat(waiting.path("suspect").asBoolean()).isFalse();
        JsonNode ration = waiting.path("checks").get(1);
        assertThat(ration.path("result").asText()).isEqualTo("WARN");
        assertThat(ration.path("detail").asText()).contains("Thêm nửa bao cho bê yếu");
        // Nothing in the feed log until the owner accepts.
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?", Integer.class, a.farm())).isZero();
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForObject("select quantity from daily_feed_logs where farm_id=?", BigDecimal.class, a.farm()))
                .isEqualByComparingTo("37.5");
    }

    @Test
    void aFeedingThatCannotAddUpIsSuspectAndTheOwnerIsToldAtOnce() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");

        start(a, task);
        // Nothing taken from the store and none open in the barn, yet two bags poured, with the same photo twice
        // within seconds.
        evidence(mai, task, 0, 0);
        bind(mai, task, 1, photo(mai, task, 0x336633));
        evidence(mai, task, 2, 2);
        bind(mai, task, 3, photo(mai, task, 0x336633));

        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of("note", "Bò ăn mạnh"), 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode waiting = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0);
        assertThat(waiting.path("suspect").asBoolean()).isTrue();
        assertThat(waiting.path("checks").findValuesAsText("result")).containsExactly("FAIL", "FAIL", "FAIL", "FAIL");
        assertThat(jdbc.queryForObject("""
                select count(*) from notifications where farm_id=? and recipient_user_id=? and priority='HIGH' and title like 'Nghi vấn:%'
                """, Integer.class, a.farm(), a.user())).isEqualTo(1);
        // Nothing settled until the owner decides.
        assertThat(jdbc.queryForObject("select count(*) from barn_feed_bags where farm_id=?", Integer.class, a.farm())).isZero();
        // Suspect work is not passed with one press: the owner passes it anyway, with why.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 400);
        JsonNode passed = call(write(post("/work-tasks/" + task + "/review"), a),
                Map.of("decision", "ACCEPT_ANYWAY", "note", "Đã ra chuồng xem, bò đã ăn"), 200);
        assertThat(passed.at("/review/decision").asText()).isEqualTo("ACCEPT_ANYWAY");
    }

    // ---------------------------------------------------------------- helpers

    record Lot(UUID id, UUID barn) {}

    /** A lot in one barn on a plan whose 06:00 feeding is 5 kg/con of a feed counted in kg. */
    Lot lotFedFromPlan(Actor a, int heads) throws Exception {
        UUID feed = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) values (?,?,'Cám tăng trọng','kg',1,9000,'ACTIVE')", feed, a.farm());
        LocalDate start = clock.now().toLocalDate().minusDays(1);
        var feeding = Map.<String, Object>of("kind", "FEED", "title", "Cho ăn · khẩu phần A", "time", "06:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 40, "feedTypeId", feed.toString(), "quantity", 5, "unit", "kg/con");
        String template = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", List.of(feeding)), 201).path("id").asText();
        UUID lot = UUID.fromString(call(write(post("/production-batches"), a), Map.of("name", "Lô T11", "startDate", start.toString()), 201)
                .path("id").asText());
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", start.toString()), 200);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        jdbc.update("update production_batches set barn_id=? where id=?", barn, lot);
        for (int i = 0; i < heads; i++) {
            String cow = call(write(post("/cattle"), a), Map.of("code", "A" + UUID.randomUUID().toString().substring(0, 8), "breed", "Lai Sind",
                    "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                    "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
            jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?", barn, lot, UUID.fromString(cow));
        }
        return new Lot(lot, barn);
    }

    String assign(Actor a, Actor who, UUID lot, String time) throws Exception {
        JsonNode day = call(as(get("/care-plans/day?date=" + clock.now().toLocalDate()), a), null, 200);
        String slot = null;
        for (JsonNode i : day.path("items")) if (i.path("time").asText().startsWith(time)) slot = i.path("slot").asText();
        return call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", clock.now().toLocalDate().toString(),
                "slot", slot, "membershipId", who.member()), 200).path("workTaskId").asText();
    }

    void start(Actor who, String task) throws Exception {
        long version = call(as(get("/work-tasks/" + task), who), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), who), Map.of("expectedVersion", version), 200);
    }

    void evidence(Actor who, String task, int index, Object value) throws Exception {
        call(write(post("/work-tasks/" + task + "/evidence"), who), Map.of("items", List.of(Map.of("index", index, "value", value))), 200);
    }

    void bind(Actor who, String task, int index, UUID photo) throws Exception {
        call(write(post("/work-tasks/" + task + "/evidence-files"), who), Map.of("index", index, "attachmentIds", List.of(photo)), 200);
    }

    /** A scanned photo of one colour, uploaded for the task. */
    UUID photo(Actor who, String task, int rgb) throws Exception {
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 3; x++) for (int y = 0; y < 2; y++) image.setRGB(x, y, rgb);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        byte[] bytes = out.toByteArray();
        UUID file = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of("purpose", "WORK_TASK_EVIDENCE",
                "parentId", task, "fileName", "mang.png", "declaredMediaType", "image/png", "expectedBytes", bytes.length), 201)
                .path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", file), who).contentType("image/png").content(bytes)).andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, file);
        assertThat(processing.process(file, attempt, jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, file))).isTrue();
        return file;
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                for (String t : List.of("work_task_evidence_file_links", "work_task_evidence_files", "attachment_bindings", "barn_feed_bags"))
                    if (exists(t)) jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, a.farm());
                jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
                for (String t : List.of("attachment_command_receipts", "attachment_upload_attempts", "attachments", "attachment_capacity"))
                    jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                jdbc.update("update production_batches set barn_id=null where farm_id=?", a.farm());
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?", a.farm());
                for (String t : List.of("work_task_review_events", "work_task_specs", "work_time_slots", "work_time_plan_history", "work_time_plans",
                        "work_execution_rounds", "sync_change_logs", "sync_farm_counters", "notifications", "operations_audit_logs",
                        "work_tasks", "production_batch_care_plans", "care_templates", "farm_worker_barns", "feed_completeness_confirmations",
                        "batch_feed_revisions", "cattle_batch_memberships", "expense_records", "daily_feed_logs", "feeding_schedules", "cattle_command_receipts",
                        "cattle_audit_logs", "growth_records", "cattle_movement_records", "cattle_intake_records", "health_records", "cattle",
                        "barns", "production_batches", "feed_types", "farm_subscriptions"))
                    if (exists(t)) jdbc.update("delete from " + t + " where farm_id=?", a.farm());
            }
            for (Actor a : actors) jdbc.update("delete from notification_preferences where farm_membership_id=?", a.member());
            for (Actor a : actors) jdbc.update("delete from farm_memberships where farm_id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from farms where id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from users where id=?", a.user());
        });
        storage.reset();
    }

    boolean exists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "feed_check_verify." + table));
    }

    Actor owner() throws Exception {
        String n = "fck_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
        actors.add(a);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("feed_check_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
