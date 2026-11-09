package com.smartcattle.core_service.integration.operations.careplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Care templates: a day calendar of fixed tasks and phases, applied to a lot as a snapshot from a start day. */
@SpringBootTest(properties = {"spring.flyway.default-schema=phase1d_feed_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1d_feed_verify", "spring.datasource.hikari.schema=phase1d_feed_verify"})
@AutoConfigureMockMvc
class CareTemplateIntegrationTest {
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
                for (String t : List.of("production_batch_care_plans", "care_templates", "cattle_command_receipts",
                        "production_batches", "farm_subscriptions", "farm_memberships")) {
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
    void aTemplateIsSavedReadAndAppliedToALotAsASnapshot() throws Exception {
        Actor a = owner();
        JsonNode created = call(write(post("/care-templates"), a), template("Vỗ béo 40 ngày", 40), 201);
        String id = created.path("id").asText();
        assertThat(created.path("lengthDays").asInt()).isEqualTo(40);
        assertThat(created.path("phases")).hasSize(2);
        assertThat(created.path("tasks")).hasSize(3);
        assertThat(created.path("tasks").get(0).path("time").asText()).startsWith("06:00");
        assertThat(created.path("lotCount").asLong()).isZero();

        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T9", "startDate", "2026-09-01"), 201).path("id").asText();
        JsonNode plan = call(write(put("/production-batches/" + lot + "/care-plan"), a),
                Map.of("templateId", id, "startDate", "2026-09-01"), 200);
        assertThat(plan.path("templateName").asText()).isEqualTo("Vỗ béo 40 ngày");
        assertThat(plan.path("startDate").asText()).isEqualTo("2026-09-01");
        assertThat(plan.path("tasks")).hasSize(3);

        // Editing the template later does not change the lot's copy.
        var edited = template("Vỗ béo 45 ngày", 45);
        call(write(put("/care-templates/" + id), a), edited, 200);
        JsonNode kept = read(a, "/production-batches/" + lot + "/care-plan");
        assertThat(kept.path("templateName").asText()).isEqualTo("Vỗ béo 40 ngày");
        assertThat(kept.path("lengthDays").asInt()).isEqualTo(40);

        JsonNode list = read(a, "/care-templates");
        assertThat(list).hasSize(1);
        assertThat(list.get(0).path("name").asText()).isEqualTo("Vỗ béo 45 ngày");
        assertThat(list.get(0).path("lotCount").asLong()).isEqualTo(1);
        assertThat(read(a, "/care-plans").get(0).path("productionBatchId").asText()).isEqualTo(lot);

        // Deleting the template keeps the lot's plan; removing the plan leaves the lot without one.
        call(write(delete("/care-templates/" + id), a), null, 200);
        assertThat(read(a, "/production-batches/" + lot + "/care-plan").path("templateId").isNull()).isTrue();
        call(write(delete("/production-batches/" + lot + "/care-plan"), a), null, 200);
        call(as(get("/production-batches/" + lot + "/care-plan"), a), null, 404);
    }

    @Test
    void daysPhasesAndTasksMustFitTheTemplate() throws Exception {
        Actor a = owner();
        var tooLong = template("Mẫu", 10);
        call(write(post("/care-templates"), a), tooLong, 400);
        var overlap = template("Mẫu", 40);
        overlap.put("phases", List.of(phase("A", 1, 20), phase("B", 15, 40)));
        call(write(post("/care-templates"), a), overlap, 400);
        var noDays = new HashMap<String, Object>(template("Mẫu", 40));
        noDays.put("lengthDays", 0);
        call(write(post("/care-templates"), a), noDays, 400);
    }

    @Test
    void aPhaseKeepsItsColourAndNote() throws Exception {
        Actor a = owner();
        var t = template("Mẫu màu", 40);
        var first = new HashMap<String, Object>(phase("Nhập và theo dõi", 1, 14));
        first.put("color", "#2f7d76");
        first.put("note", "Theo dõi sức khoẻ sau nhập");
        t.put("phases", List.of(first, phase("Vỗ béo", 15, 40)));
        JsonNode created = call(write(post("/care-templates"), a), t, 201);
        assertThat(created.at("/phases/0/color").asText()).isEqualTo("#2f7d76");
        assertThat(created.at("/phases/0/note").asText()).isEqualTo("Theo dõi sức khoẻ sau nhập");
        assertThat(created.at("/phases/1/color").isNull()).isTrue();
        JsonNode again = read(a, "/care-templates/" + created.path("id").asText());
        assertThat(again.at("/phases/0/color").asText()).isEqualTo("#2f7d76");

        first.put("color", "red");
        call(write(post("/care-templates"), a), t, 400);
    }

    @Test
    void aLotsOwnCopyCanChangeItsDaysAndPhasesWithoutTouchingTheTemplate() throws Exception {
        Actor a = owner();
        String id = call(write(post("/care-templates"), a), template("Vỗ béo 40 ngày", 40), 201).path("id").asText();
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T10", "startDate", "2026-10-03"), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", id, "startDate", "2026-10-03"), 200);

        var longer = new HashMap<String, Object>(phase("Nhập", 1, 10));
        longer.put("color", "#0e7490");
        JsonNode plan = call(write(patch("/production-batches/" + lot + "/care-plan"), a),
                Map.of("lengthDays", 45, "phases", List.of(longer, phase("Vỗ béo", 11, 45))), 200);
        assertThat(plan.path("lengthDays").asInt()).isEqualTo(45);
        assertThat(plan.at("/phases/0/color").asText()).isEqualTo("#0e7490");
        // Daily tasks that ran to the old end follow the new one; the day-1 milestone stays.
        assertThat(plan.at("/tasks/0/toDay").asInt()).isEqualTo(45);
        assertThat(plan.at("/tasks/2/toDay").asInt()).isEqualTo(1);
        assertThat(read(a, "/care-templates/" + id).path("lengthDays").asInt()).isEqualTo(40);

        // Shorter than the tasks reach: they are cut to the new end.
        JsonNode shorter = call(write(patch("/production-batches/" + lot + "/care-plan"), a),
                Map.of("lengthDays", 30, "phases", List.of(phase("Cả kỳ", 1, 30))), 200);
        assertThat(shorter.at("/tasks/0/toDay").asInt()).isEqualTo(30);
        call(write(patch("/production-batches/" + lot + "/care-plan"), a),
                Map.of("lengthDays", 30, "phases", List.of(phase("A", 1, 20), phase("B", 15, 30))), 400);
        call(write(patch("/production-batches/" + lot + "/care-plan"), worker(a)),
                Map.of("lengthDays", 30, "phases", List.of(phase("Cả kỳ", 1, 30))), 403);
    }

    @Test
    void onlyTheOwnerWritesAndTemplatesStayInTheirFarm() throws Exception {
        Actor a = owner();
        String id = call(write(post("/care-templates"), a), template("Vỗ béo 40 ngày", 40), 201).path("id").asText();
        Actor w = worker(a);
        call(write(post("/care-templates"), w), template("Khác", 40), 403);
        call(write(put("/care-templates/" + id), w), template("Khác", 40), 403);
        assertThat(read(w, "/care-templates")).hasSize(1);
        Actor other = owner();
        call(as(get("/care-templates/" + id), other), null, 404);
        String lot = call(write(post("/production-batches"), other), Map.of("name", "Lô X", "startDate", "2026-09-01"), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), other), Map.of("templateId", id, "startDate", "2026-09-01"), 404);
    }

    // ---------------------------------------------------------------- helpers

    static Map<String, Object> phase(String name, int from, int to) {
        return Map.of("name", name, "fromDay", from, "toDay", to);
    }

    @Test
    void aTreatmentProtocolIsATemplateForOneCowKeptApartFromLotMethods() throws Exception {
        Actor a = owner();
        var dose = task("CARE", "Tiêm kháng sinh", "07:00", 15, 1, 5);
        dose.put("quantity", 1);
        dose.put("unit", "ml/10kg");
        var protocol = new HashMap<String, Object>(Map.of("name", "Viêm da nổi cục 14 ngày", "lengthDays", 14, "scope", "CATTLE",
                "phases", List.of(phase("Điều trị", 1, 5), phase("Theo dõi", 6, 14)),
                "tasks", List.of(dose, task("CARE", "Đo nhiệt", "16:00", 10, 1, 14)),
                "protocol", Map.of("disease", "Viêm da nổi cục", "signs", List.of("SKIN_NODULES"), "assessDay", 7,
                        "contagious", true, "escalation", "Ngày 7 chưa đỡ: đợt 2; 2 đợt không đỡ: đề nghị loại thải")));
        JsonNode created = call(write(post("/care-templates"), a), protocol, 201);
        assertThat(created.path("scope").asText()).isEqualTo("CATTLE");
        assertThat(created.at("/protocol/assessDay").asInt()).isEqualTo(7);
        assertThat(created.at("/protocol/contagious").asBoolean()).isTrue();
        call(write(post("/care-templates"), a), template("Vỗ béo 40 ngày", 40), 201);

        // Lot pages see lot methods only; the health book asks for protocols.
        assertThat(names(call(as(get("/care-templates"), a), null, 200))).containsExactly("Vỗ béo 40 ngày");
        assertThat(names(call(as(get("/care-templates?scope=CATTLE"), a), null, 200))).containsExactly("Viêm da nổi cục 14 ngày");

        // A protocol has no feeding, says what it treats and is judged within its days; it never goes on a lot.
        var feeding = new HashMap<>(protocol);
        feeding.put("tasks", List.of(task("FEED", "Cho ăn", "06:00", 30, 1, 14)));
        call(write(post("/care-templates"), a), feeding, 400);
        var bare = new HashMap<>(protocol);
        bare.remove("protocol");
        call(write(post("/care-templates"), a), bare, 400);
        var late = new HashMap<>(protocol);
        late.put("protocol", Map.of("disease", "Viêm da nổi cục", "assessDay", 20));
        call(write(post("/care-templates"), a), late, 400);
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T9", "startDate", "2026-09-01"), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a),
                Map.of("templateId", created.path("id").asText(), "startDate", "2026-09-01"), 400);
    }

    static List<String> names(JsonNode templates) {
        var out = new ArrayList<String>();
        templates.forEach(t -> out.add(t.path("name").asText()));
        return out;
    }

    static Map<String, Object> task(String kind, String title, String time, int minutes, int from, int to) {
        return new HashMap<>(Map.of("kind", kind, "title", title, "time", time, "durationMinutes", minutes, "fromDay", from, "toDay", to));
    }

    /** Two phases over 40 days; tasks reach day 40, so a template under 40 days is refused. */
    static HashMap<String, Object> template(String name, int days) {
        var feed = task("FEED", "Cho ăn · khẩu phần A", "06:00", 30, 1, 40);
        feed.put("quantity", 4);
        feed.put("unit", "kg/con");
        return new HashMap<>(Map.of("name", name, "lengthDays", days,
                "phases", List.of(phase("Nhập và theo dõi", 1, 14), phase("Vỗ béo", 15, 40)),
                "tasks", List.of(feed, task("CLEAN", "Dọn chuồng", "17:00", 45, 1, 40),
                        task("VACCINE", "Tiêm tụ huyết trùng", "15:30", 40, 1, 1))));
    }

    Actor owner() throws Exception {
        String n = "ctpl_" + UUID.randomUUID().toString().replace("-", "");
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
}
