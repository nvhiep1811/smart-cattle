package com.smartcattle.core_service.integration.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Barn setup: purpose, layout type, size and rows × slots, with capacity derived for slotted barns. */
@SpringBootTest(properties = {"spring.flyway.default-schema=barn_layout_verify",
        "spring.jpa.properties.hibernate.default_schema=barn_layout_verify",
        "spring.datasource.hikari.schema=barn_layout_verify"})
@AutoConfigureMockMvc
class BarnLayoutIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) { }
    final List<Actor> owners = new ArrayList<>();

    @AfterEach
    void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("barn_layout_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                for (String t : List.of("notifications", "feed_completeness_confirmations", "batch_feed_revisions",
                        "cattle_batch_memberships", "expense_records", "operations_audit_logs", "work_tasks",
                        "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "barn_layout_verify." + t))) {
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
    void slottedBarnDerivesCapacityFromRowsAndSlots() throws Exception {
        Actor a = owner();
        var created = call(as(post("/barns"), a), Map.of("name", "Chuồng A", "layout", layout("FATTENING", "TIE_STALL", 20, 8, 2, 15)), 201);
        assertThat(created.path("capacity").asInt()).isEqualTo(30);
        JsonNode l = created.path("layout");
        assertThat(l.path("purpose").asText()).isEqualTo("FATTENING");
        assertThat(l.path("layoutType").asText()).isEqualTo("TIE_STALL");
        assertThat(l.path("lengthM").decimalValue()).isEqualByComparingTo("20");
        assertThat(l.path("widthM").decimalValue()).isEqualByComparingTo("8");
        assertThat(l.path("rowCount").asInt()).isEqualTo(2);
        assertThat(l.path("slotsPerRow").asInt()).isEqualTo(15);

        String id = created.path("id").asText();
        assertThat(read(a, "/barns/" + id).path("layout").path("slotsPerRow").asInt()).isEqualTo(15);
        JsonNode summary = read(a, "/barns/overview").path("barns").get(0);
        assertThat(summary.path("layout").path("rowCount").asInt()).isEqualTo(2);
        assertThat(summary.path("layout").path("layoutType").asText()).isEqualTo("TIE_STALL");
    }

    @Test
    void layoutRulesAreEnforced() throws Exception {
        Actor a = owner();
        var mismatch = new HashMap<String, Object>(Map.of("name", "X1", "capacity", 40, "layout", layout("FATTENING", "PEN", null, null, 2, 15)));
        call(as(post("/barns"), a), mismatch, 400);
        call(as(post("/barns"), a), Map.of("name", "X2", "layout", layout("FATTENING", "PEN", null, null, 2, null)), 400);
        call(as(post("/barns"), a), Map.of("name", "X3", "capacity", 10, "layout", layout("FATTENING", "GROUP", null, null, 2, 5)), 400);
        call(as(post("/barns"), a), Map.of("name", "X4", "capacity", 10, "layout", layout("FATTENING", "GROUP", 20, null, null, null)), 400);
        call(as(post("/barns"), a), Map.of("name", "X5", "layout", layout("FATTENING", "GROUP", 20, 8, null, null)), 400);
        call(as(post("/barns"), a), Map.of("name", "X6", "capacity", 10, "layout", layout("FATTENING", "GROUP", 0, 8, null, null)), 400);
        var group = call(as(post("/barns"), a), Map.of("name", "X7", "capacity", 35, "layout", layout("ISOLATION", "GROUP", 20, 8, null, null)), 201);
        assertThat(group.path("capacity").asInt()).isEqualTo(35);
        assertThat(group.path("layout").path("rowCount").isNull()).isTrue();
    }

    @Test
    void oldClientsKeepWorkingAndUpdatesReplaceTheLayout() throws Exception {
        Actor a = owner();
        var plain = call(as(post("/barns"), a), Map.of("name", "Chuồng cũ", "capacity", 30), 201);
        assertThat(plain.path("layout").path("layoutType").asText()).isEqualTo("GROUP");
        assertThat(plain.path("layout").path("purpose").isNull()).isTrue();
        String id = plain.path("id").asText();
        cattle(a, id);
        cattle(a, id);
        cattle(a, id);

        // Too small for the three cattle already in it.
        call(as(patch("/barns/" + id), a), Map.of("layout", layout("FATTENING", "TIE_STALL", null, null, 1, 2)), 409);
        var slotted = call(as(patch("/barns/" + id), a), Map.of("layout", layout("FATTENING", "TIE_STALL", 12, 6, 2, 6)), 200);
        assertThat(slotted.path("capacity").asInt()).isEqualTo(12);
        // A rename leaves the layout alone.
        var renamed = call(as(patch("/barns/" + id), a), Map.of("name", "Chuồng mới"), 200);
        assertThat(renamed.path("layout").path("slotsPerRow").asInt()).isEqualTo(6);
        // A capacity that disagrees with the slots is refused.
        call(as(patch("/barns/" + id), a), Map.of("capacity", 20), 400);
        var back = call(as(patch("/barns/" + id), a), Map.of("capacity", 8, "layout", layout("FATTENING", "GROUP", 12, 6, null, null)), 200);
        assertThat(back.path("capacity").asInt()).isEqualTo(8);
        assertThat(back.path("layout").path("slotsPerRow").isNull()).isTrue();
    }

    @Test
    void workersReadNormsButCannotChangeBarnsAndTheDatabaseKeepsSlotsConsistent() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        String id = call(as(post("/barns"), a), Map.of("name", "Chuồng B", "capacity", 10), 201).path("id").asText();
        call(as(patch("/barns/" + id), w), Map.of("layout", layout("FATTENING", "PEN", null, null, 2, 5)), 403);

        JsonNode norms = read(w, "/barns/area-norms");
        assertThat(norms).hasSize(7);
        assertThat(texts(norms, "purpose")).contains("FATTENING", "YOUNG_STOCK", "WEANED_CALF", "BREEDING", "PRE_SALE", "ISOLATION", "OTHER");
        for (JsonNode n : norms) {
            if (n.path("purpose").asText().equals("FATTENING")) assertThat(n.path("areaPerHeadM2").decimalValue()).isEqualByComparingTo("4.5");
        }

        assertThatThrownBy(() -> jdbc.update("update barns set layout_type='PEN', row_count=2, slots_per_row=3, capacity=10 where id=?::uuid", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------------------------------------------------------------- helpers

    static Map<String, Object> layout(String purpose, String type, Integer length, Integer width, Integer rows, Integer slots) {
        var m = new HashMap<String, Object>();
        m.put("purpose", purpose);
        m.put("layoutType", type);
        m.put("lengthM", length);
        m.put("widthM", width);
        m.put("rowCount", rows);
        m.put("slotsPerRow", slots);
        return m;
    }

    Actor owner() throws Exception {
        String n = "barnlay_" + UUID.randomUUID().toString().replace("-", "");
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

    void cattle(Actor a, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", "C" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY", "barnId", barn));
        call(as(post("/cattle"), a), c, 201);
    }

    static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.path(field).asText()));
        return out;
    }
}
