package com.smartcattle.core_service.integration.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Each animal in a tie-stall or pen barn sits in one numbered slot (row by row, from 1). */
@SpringBootTest(properties = {"spring.flyway.default-schema=barn_slot_verify",
        "spring.jpa.properties.hibernate.default_schema=barn_slot_verify",
        "spring.datasource.hikari.schema=barn_slot_verify"})
@AutoConfigureMockMvc
class BarnSlotIntegrationTest {
    /** Business today is 2026-09-30, so the 14-day health window starts 2026-09-17. */
    @TestConfiguration
    static class BusinessTime {
        @Bean @Primary
        OperationsClock testOperationsClock() {
            return new OperationsClock(Clock.fixed(Instant.parse("2026-09-30T05:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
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
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("barn_slot_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                for (String t : List.of("diagnosis_records", "diagnosis_previews",
                        "vaccination_records", "vaccination_targets", "vaccination_schedules", "notifications", "notification_deliveries",
                        "notification_events", "feed_completeness_confirmations", "batch_feed_revisions",
                        "cattle_batch_memberships", "expense_records", "operations_audit_logs", "work_tasks", "health_records",
                        "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "barn_slot_verify." + t))) {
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
    void newCattleTakeTheLowestFreeSlotAndTheBarnListsThem() throws Exception {
        Actor a = owner();
        String pen = slotted(a, "Chuồng ô", 2, 3);
        String c1 = cattle(a, "P-02", pen);
        String c2 = cattle(a, "P-01", pen);
        call(as(post("/health-records"), a), Map.of("cattleId", c2, "observedAt", "2026-09-20T08:00:00", "symptoms", "Sốt",
                "severity", "MODERATE", "temperature", 39.6), 201);
        growth(a, c1, "2026-09-25T08:00:00", 310);

        JsonNode slots = read(a, "/barns/" + pen + "/slots");
        assertThat(slots.path("capacity").asInt()).isEqualTo(6);
        assertThat(slots.path("layout").path("slotsPerRow").asInt()).isEqualTo(3);
        JsonNode cattle = slots.path("cattle");
        assertThat(cattle).hasSize(2);
        assertThat(cattle.get(0).path("code").asText()).isEqualTo("P-02");
        assertThat(cattle.get(0).path("slotNo").asInt()).isEqualTo(1);
        assertThat(cattle.get(0).path("latestWeightKg").decimalValue()).isEqualByComparingTo("310");
        assertThat(cattle.get(1).path("slotNo").asInt()).isEqualTo(2);
        assertThat(cattle.get(1).path("latestHealth").path("severity").asText()).isEqualTo("MODERATE");
        assertThat(cattle.get(1).path("latestHealth").path("temperature").decimalValue()).isEqualByComparingTo("39.6");
        assertThat(cattle.get(0).path("latestHealth").isNull()).isTrue();
        assertThat(cattle.get(1).path("latestWeightKg").decimalValue()).isEqualByComparingTo("200");   // intake

        JsonNode summary = barnSummary(read(a, "/barns/overview"), pen);
        assertThat(texts(summary.path("occupiedSlots"))).containsExactly("1", "2");
        assertThat(summary.path("attention").get(0).path("slotNo").asInt()).isEqualTo(2);
    }

    @Test
    void movesPlaceCattleInAChosenOrFreeSlot() throws Exception {
        Actor a = owner();
        String group = groupBarn(a, "Chuồng chung", 10);
        String pen = slotted(a, "Chuồng ô", 2, 3);
        String x = cattle(a, "X-01", group);
        String y = cattle(a, "Y-01", group);
        String z = cattle(a, "Z-01", group);

        var moved = move(a, x, pen, 5, 201);
        assertThat(moved.path("toSlotNo").asInt()).isEqualTo(5);
        move(a, y, pen, 5, 409);                       // taken
        move(a, y, pen, 7, 400);                       // beyond 2 × 3
        assertThat(move(a, y, pen, null, 201).path("toSlotNo").asInt()).isEqualTo(1);   // lowest free
        move(a, z, group, null, 409);                  // already there
        move(a, x, group, 3, 400);                     // group housing has no slots
        assertThat(move(a, x, group, null, 201).path("toSlotNo").isNull()).isTrue();
        assertThat(texts(read(a, "/barns/" + pen + "/slots").path("cattle"), "code")).containsExactly("Y-01");
    }

    @Test
    void ownersMoveCattleToAnotherSlotOfTheirBarn() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        String pen = slotted(a, "Chuồng ô", 2, 3);
        String group = groupBarn(a, "Chuồng chung", 5);
        String c1 = cattle(a, "S-01", pen);
        cattle(a, "S-02", pen);
        String loose = cattle(a, "S-03", group);

        assertThat(call(as(put("/cattle/" + c1 + "/slot"), a), Map.of("slotNo", 6), 200).path("slotNo").asInt()).isEqualTo(6);
        call(as(put("/cattle/" + c1 + "/slot"), a), Map.of("slotNo", 2), 409);
        call(as(put("/cattle/" + c1 + "/slot"), a), Map.of("slotNo", 9), 400);
        call(as(put("/cattle/" + c1 + "/slot"), w), Map.of("slotNo", 4), 403);
        call(as(put("/cattle/" + loose + "/slot"), a), Map.of("slotNo", 1), 400);
        assertThat(jdbc.queryForObject("select count(*) from cattle_audit_logs where cattle_id=?::uuid and action='SLOT_CHANGE'",
                Integer.class, c1)).isEqualTo(1);
    }

    @Test
    void layoutChangesKeepSlotsConsistent() throws Exception {
        Actor a = owner();
        String pen = slotted(a, "Chuồng ô", 2, 3);
        String c1 = cattle(a, "L-02", pen);
        String c2 = cattle(a, "L-01", pen);
        call(as(put("/cattle/" + c2 + "/slot"), a), Map.of("slotNo", 6), 200);

        // Shrinking to 1 × 3 would drop slot 6.
        call(as(patch("/barns/" + pen), a), Map.of("layout", layout("PEN", 1, 3)), 409);
        // Group housing clears every slot.
        call(as(patch("/barns/" + pen), a), Map.of("capacity", 6, "layout", layout("GROUP", null, null)), 200);
        assertThat(texts(read(a, "/barns/" + pen + "/slots").path("cattle"), "slotNo")).containsOnly("null");
        // Back to pens: cattle without a slot take free slots in code order.
        call(as(patch("/barns/" + pen), a), Map.of("layout", layout("TIE_STALL", 2, 3)), 200);
        JsonNode cattle = read(a, "/barns/" + pen + "/slots").path("cattle");
        assertThat(texts(cattle, "code")).containsExactly("L-01", "L-02");
        assertThat(texts(cattle, "slotNo")).containsExactly("1", "2");

        assertThatThrownBy(() -> jdbc.update("update cattle set slot_no=1 where id=?::uuid", c1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void eventTimesAreCheckedAgainstTheBusinessClockNotTheServerZone() throws Exception {
        Actor a = owner();
        String group = groupBarn(a, "Chuồng chung", 10);
        String pen = slotted(a, "Chuồng ô", 1, 3);
        String cow = cattle(a, "T-01", group);
        // Business now is 2026-09-30 12:00 in Asia/Ho_Chi_Minh, whatever zone the JVM runs in.
        var later = Map.of("toBarnId", pen, "movedAt", "2026-09-30T13:00:00", "reason", "Sắp xếp lại");
        call(as(post("/cattle/" + cow + "/movements"), a), later, 400);
        var earlier = Map.of("toBarnId", pen, "movedAt", "2026-09-30T11:00:00", "reason", "Sắp xếp lại");
        call(as(post("/cattle/" + cow + "/movements"), a), earlier, 201);
    }

    @Test
    void everyAnimalCarriesItsHealthIndexFromFarmRecords() throws Exception {
        Actor a = owner();
        String pen = slotted(a, "Chuồng ô", 1, 3);
        String sick = cattle(a, "H-01", pen);
        cattle(a, "H-02", pen);
        // 300 → 320 kg over 20 days: 1.00 kg/day.
        growth(a, sick, "2026-09-05T07:30:00", 300);
        growth(a, sick, "2026-09-25T07:30:00", 320);
        call(as(post("/health-records"), a), Map.of("cattleId", sick, "observedAt", "2026-09-29T07:30:00",
                "symptoms", "Sốt cao, bỏ ăn", "severity", "MODERATE", "temperature", 40.0), 201);
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,status,created_by)
                values (?,?,'CATTLE','LMLM','Lở mồm long móng','2 ml','2026-09-20','PLANNED',?)""", schedule, a.farm(), a.user());
        jdbc.update("insert into vaccination_targets(id,farm_id,schedule_id,cattle_id,selected,status) values (?,?,?,?::uuid,true,'PENDING')",
                UUID.randomUUID(), a.farm(), schedule, sick);
        // A saved AI skin scan, shaped like AgentFarmReportReadIntegrationTest's fixture.
        UUID scan = UUID.randomUUID();
        jdbc.update("""
                insert into diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,image_object_key,
                  created_at,expires_at,next_cleanup_at,state,version,attempt_token,diagnosis_id)
                values (?,?,?::uuid,?,'{}'::jsonb,?,'image/jpeg',?,now(),now()+interval '1 hour',now()+interval '1 hour','SAVED',1,?,?)""",
                scan, a.farm(), sick, a.user(), "a".repeat(64),
                "farms/" + a.farm() + "/diagnosis-previews/" + scan + "/" + "a".repeat(64) + ".jpg", UUID.randomUUID(), scan);
        jdbc.update("""
                insert into diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,
                  model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at)
                values (?,?,?::uuid,?,?,'private/key','image/jpeg','LSD',81,'test','Viêm da nổi cục','Nốt sần trên da',false,5,
                  'Chỉ để tham khảo','2026-09-28T01:00:00Z')""", scan, a.farm(), sick, scan, a.user());

        JsonNode cattle = read(a, "/barns/" + pen + "/slots").path("cattle");
        JsonNode index = cattle.get(0).path("healthIndex");
        assertThat(texts(index.path("factors"), "points")).containsExactly("5", "25", "8", "0", "3");
        assertThat(index.path("score").asInt()).isEqualTo(41);
        assertThat(index.path("temperature").path("celsius").decimalValue()).isEqualByComparingTo("40.0");
        assertThat(index.path("dailyGain").path("kgPerDay").decimalValue()).isEqualByComparingTo("1.00");
        assertThat(index.path("dailyGain").path("gainKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(index.path("cases").path("worst").asText()).isEqualTo("MODERATE");
        assertThat(index.path("vaccination").path("overdue").asInt()).isEqualTo(1);
        assertThat(index.path("skinScan").path("label").asText()).isEqualTo("LSD");

        JsonNode fresh = cattle.get(1).path("healthIndex");
        assertThat(fresh.path("score").asInt()).isEqualTo(100);
        assertThat(texts(fresh.path("factors"), "points")).containsExactly("null", "null", "20", "null", "null");
        assertThat(fresh.path("temperature").isNull()).isTrue();
    }

    // ---------------------------------------------------------------- helpers

    static Map<String, Object> layout(String type, Integer rows, Integer slots) {
        var m = new HashMap<String, Object>();
        m.put("layoutType", type);
        m.put("rowCount", rows);
        m.put("slotsPerRow", slots);
        return m;
    }

    String slotted(Actor a, String name, int rows, int slots) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "layout", layout("PEN", rows, slots)), 201).path("id").asText();
    }

    String groupBarn(Actor a, String name, int capacity) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "capacity", capacity), 201).path("id").asText();
    }

    JsonNode move(Actor a, String cattle, String barn, Integer slot, int code) throws Exception {
        var body = new HashMap<String, Object>(Map.of("toBarnId", barn, "movedAt", "2026-09-28T10:30:00", "reason", "Sắp xếp lại"));
        if (slot != null) body.put("slotNo", slot);
        return call(as(post("/cattle/" + cattle + "/movements"), a), body, code);
    }

    Actor owner() throws Exception {
        String n = "barnslot_" + UUID.randomUUID().toString().replace("-", "");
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

    String cattle(Actor a, String code, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", code, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200,
                "initialHealthStatus", "HEALTHY", "barnId", barn));
        return call(as(post("/cattle"), a), c, 201).path("id").asText();
    }

    void growth(Actor a, String cattle, String at, int kg) throws Exception {
        call(as(post("/cattle/" + cattle + "/growth-records"), a), Map.of("measuredAt", at, "weightKg", kg), 201);
    }

    static JsonNode barnSummary(JsonNode overview, String id) {
        for (JsonNode b : overview.path("barns")) if (b.path("id").asText().equals(id)) return b;
        throw new AssertionError("barn " + id + " missing");
    }

    static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.path(field).isNull() ? "null" : n.path(field).asText()));
        return out;
    }
}
