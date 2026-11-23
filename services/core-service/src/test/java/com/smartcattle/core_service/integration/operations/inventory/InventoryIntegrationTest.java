package com.smartcattle.core_service.integration.operations.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.sql.Timestamp;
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

/** Stock book: on hand = receipts − issues − losses − feeding logged since the first movement; days left from daily feeding plans. */
@SpringBootTest(properties = {"spring.flyway.default-schema=phase1d_feed_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1d_feed_verify", "spring.datasource.hikari.schema=phase1d_feed_verify"})
@AutoConfigureMockMvc
class InventoryIntegrationTest {
    /** Business today is 2026-09-09 (22:00 in Asia/Ho_Chi_Minh). */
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
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase1d_feed_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                for (String t : List.of("work_time_slots", "work_time_plan_history", "work_time_plans", "work_execution_rounds"))
                    jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                for (String t : List.of("inventory_movements", "cattle_command_receipts", "notifications", "notification_deliveries", "notification_events", "expense_records", "operations_audit_logs",
                        "work_tasks", "daily_feed_logs", "feeding_schedules", "production_batch_care_plans", "care_templates",
                        "cattle_batch_memberships", "cattle_audit_logs", "growth_records", "cattle_movement_records", "cattle_intake_records",
                        "health_case_events", "health_records", "health_cases", "cattle", "production_batches", "feed_types", "medications", "barns", "farm_subscriptions",
                        "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "phase1d_feed_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
            }
            for (Actor a : owners) jdbc.update("delete from users where id=?", a.user());
        });
    }

    @Test
    void stockIsTheBookLessLoggedFeedingAndRunsOutByThePlannedRation() throws Exception {
        Actor a = owner();
        String feed = feedType(a, "Cám hỗn hợp A", "bao", 50);
        String barn = call(write(post("/barns"), a), Map.of("name", "Chuồng A", "capacity", 20), 201).path("id").asText();
        var schedule = new HashMap<String, Object>(Map.of("barnId", barn, "feedTypeId", feed, "plannedQuantity", 4,
                "scheduledTime", "07:00", "startDate", "2026-09-01", "frequency", "DAILY", "durationMinutes", 30));
        call(write(post("/feeding-schedules"), a), schedule, 201);

        move(a, feed, "RECEIPT", "20", "2026-09-01T08:00:00", 480000, 201);
        move(a, feed, "ISSUE", "1", "2026-09-02T08:00:00", null, 201);
        move(a, feed, "LOSS", "0.5", "2026-09-03T08:00:00", null, 201);
        // 100 kg fed = 2 bao; a voided log and one before the first movement do not count.
        log(a, barn, feed, "2026-09-05T07:00:00", "100", "kg", "ACTIVE");
        log(a, barn, feed, "2026-09-06T07:00:00", "100", "kg", "VOIDED");
        log(a, barn, feed, "2026-08-20T07:00:00", "100", "kg", "ACTIVE");

        JsonNode item = item(read(a, "/inventory"), feed);
        assertThat(item.path("kind").asText()).isEqualTo("FEED");
        assertThat(item.path("name").asText()).isEqualTo("Cám hỗn hợp A");
        assertThat(item.path("unit").asText()).isEqualTo("bao");
        assertThat(item.path("onHand").decimalValue()).isEqualByComparingTo("16.5");
        assertThat(item.path("dailyUse").decimalValue()).isEqualByComparingTo("4");
        assertThat(item.path("runsOutOn").asText()).isEqualTo("2026-09-13");
        assertThat(item.path("consumers").get(0).path("scope").asText()).isEqualTo("BARN");
        assertThat(item.path("consumers").get(0).path("name").asText()).isEqualTo("Chuồng A");
        assertThat(item.path("consumers").get(0).path("dailyQuantity").decimalValue()).isEqualByComparingTo("4");
        assertThat(item.path("lastReceipt").path("quantity").decimalValue()).isEqualByComparingTo("20");

        JsonNode history = read(a, "/inventory/movements?kind=FEED&itemId=" + feed).path("items");
        assertThat(history).hasSize(3);
        assertThat(history.get(0).path("movement").asText()).isEqualTo("LOSS");
        assertThat(history.get(2).path("unitPrice").decimalValue()).isEqualByComparingTo("480000");
    }

    @Test
    void lotsCarePlansBookTheirFeedAndMedicineAheadAndSayWhatToBuy() throws Exception {
        Actor a = owner();
        String feed = feedType(a, "Cám hỗn hợp A", "bao", 50);
        String med = call(write(post("/medications"), a), Map.of("name", "Vắc-xin THT", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 0, "referencePrice", 5000), 201).path("id").asText();
        move(a, feed, "RECEIPT", "20", "2026-09-01T08:00:00", 480000, 201);
        move(a, med, "RECEIPT", "4", "2026-09-01T08:00:00", null, 201);

        var eat = new HashMap<String, Object>(Map.of("kind", "FEED", "title", "Cho ăn", "time", "06:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 40, "quantity", 1, "unit", "bao/con", "feedTypeId", feed));
        var jab = new HashMap<String, Object>(Map.of("kind", "VACCINE", "title", "Tiêm tụ huyết trùng", "time", "08:00", "durationMinutes", 60,
                "fromDay", 14, "toDay", 14, "quantity", 2, "unit", "ml/con", "medicationId", med));
        var template = new HashMap<String, Object>(Map.of("name", "Vỗ béo", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", List.of(eat, jab)));
        String id = call(write(post("/care-templates"), a), template, 201).path("id").asText();
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T9", "startDate", "2026-09-08"), 201).path("id").asText();
        for (int i = 0; i < 5; i++) {
            String cow = call(write(post("/cattle"), a), Map.of("code", "T9-" + i, "breed", "Lai Sind", "sex", "MALE", "birthDate", "2024-01-01",
                    "source", "Purchased", "entryDate", "2026-09-08", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201)
                    .path("id").asText();
            jdbc.update("update cattle set production_batch_id=?::uuid where id=?::uuid", lot, cow);
        }
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", id, "startDate", "2026-09-08"), 200);

        // Today is day 2: 39 feeds of a bag a head × 5 head = 195 bao; 5 bao a day lasts the 20 bao 4 days.
        JsonNode cam = item(read(a, "/inventory"), feed);
        assertThat(cam.path("planNeed").decimalValue()).isEqualByComparingTo("195");
        assertThat(cam.path("toBuy").decimalValue()).isEqualByComparingTo("175");
        assertThat(cam.path("dailyUse").decimalValue()).isEqualByComparingTo("5");
        assertThat(cam.path("runsOutOn").asText()).isEqualTo("2026-09-13");
        assertThat(cam.path("consumers").get(0).path("scope").asText()).isEqualTo("LOT");
        assertThat(cam.path("consumers").get(0).path("name").asText()).isEqualTo("Lô T9");
        // Each lot says how its use is made up: a bag a head, once a day, 5 head, from today, 195 bao to its end.
        JsonNode lotUse = cam.path("consumers").get(0);
        assertThat(lotUse.path("heads").asInt()).isEqualTo(5);
        assertThat(lotUse.path("perHead").decimalValue()).isEqualByComparingTo("1");
        assertThat(lotUse.path("times").asInt()).isEqualTo(1);
        assertThat(lotUse.path("doseUnit").asText()).isEqualTo("bao/con");
        assertThat(lotUse.path("nextUseOn").asText()).isEqualTo("2026-09-09");
        assertThat(lotUse.path("need").decimalValue()).isEqualByComparingTo("195");
        assertThat(cam.path("nextUseOn").asText()).isEqualTo("2026-09-09");
        // Day 14 (21/09): 2 ml × 5 head = 10 ml against 4 on hand.
        JsonNode tht = item(read(a, "/inventory"), med);
        assertThat(tht.path("planNeed").decimalValue()).isEqualByComparingTo("10");
        assertThat(tht.path("toBuy").decimalValue()).isEqualByComparingTo("6");
        assertThat(tht.path("runsOutOn").asText()).isEqualTo("2026-09-21");
        // Nothing today; the next use is the day-14 jab of 2 ml a head.
        assertThat(tht.path("nextUseOn").asText()).isEqualTo("2026-09-21");
        assertThat(tht.path("consumers").get(0).path("perHead").decimalValue()).isEqualByComparingTo("2");
        assertThat(tht.path("consumers").get(0).path("doseUnit").asText()).isEqualTo("ml/con");
        assertThat(tht.path("consumers").get(0).path("nextUseOn").asText()).isEqualTo("2026-09-21");

        // A daily feeding schedule on the same feed adds its 0.2 bao a day up to the plan's last day (17/10: 39 days).
        String barn = call(write(post("/barns"), a), Map.of("name", "Chuồng A", "capacity", 20), 201).path("id").asText();
        call(write(post("/feeding-schedules"), a), new HashMap<String, Object>(Map.of("barnId", barn, "feedTypeId", feed,
                "plannedQuantity", 0.2, "scheduledTime", "07:00", "startDate", "2026-09-01", "frequency", "DAILY", "durationMinutes", 30)), 201);
        JsonNode both = item(read(a, "/inventory"), feed);
        assertThat(both.path("planNeed").decimalValue()).isEqualByComparingTo("195");
        assertThat(both.path("toBuy").decimalValue()).isEqualByComparingTo("182.8");
        assertThat(both.path("dailyUse").decimalValue()).isEqualByComparingTo("5.2");

        // A cow being handled for sickness is vaccinated later, not with its lot: the day-14 jab is 4 head (8 ml) and
        // its own dose waits for its catch-up, so the medicine still needs 10 ml in all.
        String sick = jdbc.queryForObject("select id::text from cattle where production_batch_id=?::uuid order by code limit 1", String.class, lot);
        call(write(post("/health-records"), a), Map.of("cattleId", sick, "observedAt", "2026-09-09T20:00:00",
                "symptoms", "Bỏ ăn", "severity", "MODERATE"), 201);
        JsonNode later = item(read(a, "/inventory"), med);
        assertThat(later.path("planNeed").decimalValue()).isEqualByComparingTo("10");
        assertThat(later.path("consumers").get(0).path("heads").asInt()).isEqualTo(4);
        assertThat(later.path("consumers").get(0).path("need").decimalValue()).isEqualByComparingTo("8");

        // A plan item must be one of the farm's own items.
        Actor other = owner();
        eat.put("feedTypeId", feedType(other, "Cám khác", "kg", 1));
        call(write(post("/care-templates"), a), template, 400);
    }

    @Test
    void aPlanIsCheckedAgainstTheStockBeforeItIsPutOnALot() throws Exception {
        Actor a = owner();
        String cam = feedType(a, "Cám B", "bao", 25);
        String co = feedType(a, "Cỏ tươi", "bao", 20);
        move(a, cam, "RECEIPT", "100", "2026-09-01T08:00:00", 12000, 201);
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T10", "startDate", "2026-09-01"), 201).path("id").asText();
        for (int i = 0; i < 5; i++) {
            String cow = call(write(post("/cattle"), a), Map.of("code", "T10-" + i, "breed", "Lai Sind", "sex", "MALE", "birthDate", "2024-01-01",
                    "source", "Purchased", "entryDate", "2026-09-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201)
                    .path("id").asText();
            jdbc.update("update cattle set production_batch_id=?::uuid where id=?::uuid", lot, cow);
        }
        var eat = new HashMap<String, Object>(Map.of("kind", "FEED", "title", "Cho ăn", "time", "06:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 30, "quantity", 1, "unit", "bao/con", "feedTypeId", cam));
        String enough = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 30", "lengthDays", 30,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 30)), "tasks", List.of(eat)), 201).path("id").asText();

        // 100 bao against 5 bao a day: the first 20 of 30 days are covered, 50 bao more to buy; it may still go on.
        JsonNode part = call(write(post("/production-batches/" + lot + "/care-plan/check"), a),
                Map.of("templateId", enough, "startDate", "2026-09-09"), 200);
        assertThat(part.path("blocked").asBoolean()).isFalse();
        assertThat(part.path("days").asInt()).isEqualTo(30);
        assertThat(part.path("heads").asInt()).isEqualTo(5);
        JsonNode line = part.path("items").get(0);
        assertThat(line.path("need").decimalValue()).isEqualByComparingTo("150");
        assertThat(line.path("coveredDays").asInt()).isEqualTo(20);
        assertThat(line.path("runsOutOn").asText()).isEqualTo("2026-09-29");
        assertThat(line.path("toBuy").decimalValue()).isEqualByComparingTo("50");
        assertThat(line.path("blocking").asBoolean()).isFalse();

        // Grass the farm has none of is needed on day 1: the plan cannot go on until some is received.
        var graze = new HashMap<String, Object>(Map.of("kind", "FEED", "title", "Cho ăn cỏ", "time", "10:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 30, "quantity", 1, "unit", "bao/con", "feedTypeId", co));
        String bare = call(write(post("/care-templates"), a), Map.of("name", "Cỏ 30", "lengthDays", 30,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 30)), "tasks", List.of(eat, graze)), 201).path("id").asText();
        JsonNode none = call(write(post("/production-batches/" + lot + "/care-plan/check"), a),
                Map.of("templateId", bare, "startDate", "2026-09-09"), 200);
        assertThat(none.path("blocked").asBoolean()).isTrue();
        assertThat(item(none.path("items"), co).path("coveredDays").asInt()).isZero();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", bare, "startDate", "2026-09-09"), 409);

        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", enough, "startDate", "2026-09-09"), 200);
        // The lot's use also says until when it is planned.
        JsonNode stock = item(read(a, "/inventory"), cam);
        assertThat(stock.path("consumers").get(0).path("lastUseOn").asText()).isEqualTo("2026-10-08");
    }

    @Test
    void anItemWithoutMovementsHasNoStockYetAndMedicinesAreBookedByHand() throws Exception {
        Actor a = owner();
        String feed = feedType(a, "Rơm khô", "cuộn", 15);
        var medicine = new HashMap<String, Object>(Map.of("name", "Vắc-xin LMLM", "dosageForm", "Tiêm", "unit", "liều",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 0, "referencePrice", 18000));
        String med = call(write(post("/medications"), a), medicine, 201).path("id").asText();

        JsonNode rows = read(a, "/inventory");
        assertThat(item(rows, feed).path("onHand").isNull()).isTrue();
        assertThat(item(rows, feed).path("runsOutOn").isNull()).isTrue();
        move(a, med, "RECEIPT", "25", "2026-09-08T09:00:00", null, 201);
        move(a, med, "ISSUE", "3", "2026-09-09T09:00:00", null, 201);
        JsonNode vaccine = item(read(a, "/inventory"), med);
        assertThat(vaccine.path("kind").asText()).isEqualTo("MEDICATION");
        assertThat(vaccine.path("onHand").decimalValue()).isEqualByComparingTo("22");
        assertThat(vaccine.path("dailyUse").isNull()).isTrue();
    }

    @Test
    void onlyTheOwnerBooksValidMovementsOfTheirOwnItems() throws Exception {
        Actor a = owner();
        String feed = feedType(a, "Cỏ voi", "kg", 1);
        Actor w = worker(a);
        move(w, feed, "RECEIPT", "10", "2026-09-08T09:00:00", null, 403);
        call(as(get("/inventory"), w), null, 403);
        Actor other = owner();
        move(other, feed, "RECEIPT", "10", "2026-09-08T09:00:00", null, 404);
        move(a, UUID.randomUUID().toString(), "RECEIPT", "10", "2026-09-08T09:00:00", null, 404);
        move(a, feed, "RECEIPT", "0", "2026-09-08T09:00:00", null, 400);
        move(a, feed, "RECEIPT", "10", "2026-09-10T09:00:00", null, 400);
        move(a, feed, "ISSUE", "1", "2026-09-08T09:00:00", 1000, 400);

        // Replaying the same key books once and answers with the same movement.
        var body = movement("FEED", feed, "RECEIPT", "10", "2026-09-08T09:00:00", null);
        String key = UUID.randomUUID().toString();
        String first = call(as(post("/inventory/movements"), a).header("Idempotency-Key", key), body, 201).path("id").asText();
        String again = call(as(post("/inventory/movements"), a).header("Idempotency-Key", key), body, 201).path("id").asText();
        assertThat(again).isEqualTo(first);
        assertThat(item(read(a, "/inventory"), feed).path("onHand").decimalValue()).isEqualByComparingTo("10");
    }

    // ---------------------------------------------------------------- helpers

    Actor owner() throws Exception {
        String n = "inv_" + UUID.randomUUID().toString().replace("-", "");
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
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }

    JsonNode read(Actor a, String path) throws Exception { return call(as(get(path), a), null, 200); }

    String feedType(Actor a, String name, String unit, double kgPerUnit) throws Exception {
        return call(write(post("/feed-types"), a), Map.of("name", name, "unit", unit, "kgPerUnit", kgPerUnit, "referencePrice", 1000), 201)
                .path("id").asText();
    }

    static Map<String, Object> movement(String kind, String item, String movement, String quantity, String at, Integer price) {
        var m = new HashMap<String, Object>(Map.of("kind", kind, "itemId", item, "movement", movement, "quantity", quantity,
                "occurredAt", at));
        if (price != null) m.put("unitPrice", price);
        return m;
    }

    void move(Actor a, String item, String movement, String quantity, String at, Integer price, int code) throws Exception {
        String kind = jdbc.queryForObject("select count(*) from medications where id::text=?", Long.class, item) > 0 ? "MEDICATION" : "FEED";
        call(write(post("/inventory/movements"), a), movement(kind, item, movement, quantity, at, price), code);
    }

    void log(Actor a, String barn, String feed, String fedAt, String quantity, String unit, String state) {
        boolean voided = state.equals("VOIDED");
        jdbc.update("""
                insert into daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,status,
                    void_reason,voided_by,voided_at,created_by)
                values (?,?,?::uuid,?::uuid,?::timestamp,?::numeric,?,0,?::numeric,0,?,?,?,?,?)
                """, UUID.randomUUID(), a.farm(), barn, feed, fedAt, quantity, unit, quantity, state,
                voided ? "test" : null, voided ? a.user() : null, voided ? Timestamp.from(Instant.now()) : null, a.user());
    }

    static JsonNode item(JsonNode rows, String id) {
        for (JsonNode r : rows) if (r.path("itemId").asText().equals(id)) return r;
        throw new AssertionError("no inventory row for " + id + " in " + rows);
    }
}
