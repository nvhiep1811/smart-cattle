package com.smartcattle.core_service.integration.catalog;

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

/**
 * One lot, one barn: a lot is placed in a barn and holds every animal there; moving to another barn moves the animal
 * to that barn's lot, except an isolation barn, where a sick animal stays in its lot while it is watched.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=lot_barn_verify",
        "spring.jpa.properties.hibernate.default_schema=lot_barn_verify", "spring.datasource.hikari.schema=lot_barn_verify"})
@AutoConfigureMockMvc
class LotBarnIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) { }
    final List<Actor> owners = new ArrayList<>();
    int moves;

    @AfterEach
    void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("lot_barn_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : owners) {
                for (String t : List.of("sync_change_logs", "sync_farm_counters", "notifications", "operations_audit_logs", "production_batch_care_plans", "care_templates",
                        "cattle_batch_memberships", "expense_records", "cattle_command_receipts", "cattle_audit_logs",
                        "cattle_movement_records", "cattle_intake_records", "cattle", "production_batches", "barns",
                        "farm_subscriptions", "farm_memberships"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "lot_barn_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
            }
            for (Actor a : owners) jdbc.update("delete from users where id=?", a.user());
        });
    }

    @Test
    void aLotPlacedInABarnTakesTheAnimalsAlreadyThere() throws Exception {
        Actor a = owner();
        String barn = barn(a, "Chuồng A", null);
        String one = cow(a, Map.of("barnId", barn)), two = cow(a, Map.of("barnId", barn));
        JsonNode lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T11", "startDate", "2026-01-01", "barnId", barn), 201);
        assertThat(lot.path("barnId").asText()).isEqualTo(barn);
        assertThat(lotOf(a, one)).isEqualTo(lot.path("id").asText());
        assertThat(lotOf(a, two)).isEqualTo(lot.path("id").asText());
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where production_batch_id=? and effective_to is null",
                Long.class, UUID.fromString(lot.path("id").asText()))).isEqualTo(2);
    }

    @Test
    void newAnimalsJoinTheLotOfTheirBarn() throws Exception {
        Actor a = owner();
        String barn = barn(a, "Chuồng A", null), other = barn(a, "Chuồng B", null);
        String lot = lot(a, "Lô T11", barn);
        assertThat(lotOf(a, cow(a, Map.of("barnId", barn)))).isEqualTo(lot);
        // Naming only the lot puts the animal in the lot's barn.
        String byLot = cow(a, Map.of("productionBatchId", lot));
        assertThat(read(a, "/cattle/" + byLot).path("barnId").asText()).isEqualTo(barn);
        // A lot is never spread over another barn.
        call(write(post("/cattle"), a), body(Map.of("barnId", other, "productionBatchId", lot)), 400);
        String loose = cow(a, Map.of("barnId", other));
        call(write(patch("/cattle/" + loose), a), Map.of("productionBatchId", lot), 400);
    }

    @Test
    void movingFollowsTheBarnsLotButIsolationKeepsTheAnimalInItsLot() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng A", null), barnB = barn(a, "Chuồng B", null), plain = barn(a, "Chuồng C", null);
        String sick = barn(a, "Chuồng cách ly", "ISOLATION");
        String lotA = lot(a, "Lô A", barnA), lotB = lot(a, "Lô B", barnB);
        String id = cow(a, Map.of("barnId", barnA));
        cow(a, Map.of("barnId", barnA));
        String template = call(write(post("/care-templates"), a), template(), 201).path("id").asText();
        call(write(put("/production-batches/" + lotA + "/care-plan"), a), Map.of("templateId", template, "startDate", "2026-01-01"), 200);
        assertThat(headsOn(a, lotA)).isEqualTo(2);

        move(a, id, sick);
        assertThat(lotOf(a, id)).isEqualTo(lotA);
        // Fed and counted in isolation, not at the lot's trough.
        assertThat(headsOn(a, lotA)).isEqualTo(1);
        move(a, id, barnA);
        assertThat(lotOf(a, id)).isEqualTo(lotA);
        assertThat(headsOn(a, lotA)).isEqualTo(2);

        move(a, id, barnB);
        assertThat(lotOf(a, id)).isEqualTo(lotB);
        move(a, id, plain);
        assertThat(read(a, "/cattle/" + id).path("productionBatchId").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where cattle_id=?", Long.class, UUID.fromString(id)))
                .isEqualTo(3);
    }

    @Test
    void aBarnHoldsOneRunningLotAndIsolationHoldsNone() throws Exception {
        Actor a = owner();
        String barn = barn(a, "Chuồng A", null), sick = barn(a, "Chuồng cách ly", "ISOLATION");
        String lot = lot(a, "Lô T11", barn);
        call(write(post("/production-batches"), a), Map.of("name", "Lô T12", "startDate", "2026-01-01", "barnId", barn), 409);
        call(write(post("/production-batches"), a), Map.of("name", "Lô T12", "startDate", "2026-01-01", "barnId", sick), 400);
        // An unplaced lot is placed later; a finished lot frees its barn.
        String later = call(write(post("/production-batches"), a), Map.of("name", "Lô T12", "startDate", "2026-01-01"), 201).path("id").asText();
        call(write(patch("/production-batches/" + later), a), Map.of("barnId", barn), 409);
        call(write(patch("/production-batches/" + lot), a), Map.of("status", "COMPLETED"), 200);
        assertThat(call(write(patch("/production-batches/" + later), a), Map.of("barnId", barn), 200).path("barnId").asText()).isEqualTo(barn);
    }

    @Test
    void aLotMayTakeMoreBarnsButABarnHoldsOneLot() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng A", null), barnB = barn(a, "Chuồng B", null), barnC = barn(a, "Chuồng C", null);
        String sick = barn(a, "Chuồng cách ly", "ISOLATION");
        String lot = lot(a, "Lô lớn", barnA), other = lot(a, "Lô khác", barnC);
        cow(a, Map.of("barnId", barnA));

        JsonNode both = call(write(put("/production-batches/" + lot + "/barns/" + barnB), a), null, 200);
        assertThat(both.path("barnId").asText()).isEqualTo(barnA);
        assertThat(List.of(both.path("barnIds").get(0).asText(), both.path("barnIds").get(1).asText())).containsExactly(barnA, barnB);
        // Each barn one lot: not another lot's barn, not isolation, and no second lot opens in it.
        call(write(put("/production-batches/" + other + "/barns/" + barnB), a), null, 409);
        call(write(put("/production-batches/" + lot + "/barns/" + barnC), a), null, 409);
        call(write(put("/production-batches/" + lot + "/barns/" + sick), a), null, 400);
        call(write(post("/production-batches"), a), Map.of("name", "Lô mới", "startDate", "2026-01-01", "barnId", barnB), 409);
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where farm_id=? and barn_id=?", Long.class, a.farm(),
                UUID.fromString(barnB))).isEqualTo(1);

        // A cow put in either barn is the lot's; the plan counts the lot's cows in both barns.
        String inB = cow(a, Map.of("barnId", barnB));
        assertThat(lotOf(a, inB)).isEqualTo(lot);
        call(write(post("/cattle"), a), body(Map.of("barnId", barnB, "productionBatchId", lot)), 201);
        call(write(post("/cattle"), a), body(Map.of("barnId", barnC, "productionBatchId", lot)), 400);
        String template = call(write(post("/care-templates"), a), template(), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", "2026-01-01"), 200);
        assertThat(headsOn(a, lot)).isEqualTo(3);
        // Moving between the lot's barns keeps the cow in the lot.
        move(a, inB, barnA);
        assertThat(lotOf(a, inB)).isEqualTo(lot);

        // A barn the lot's cows still stand in stays; an empty one goes; the last barn stays.
        call(write(delete("/production-batches/" + lot + "/barns/" + barnB), a), null, 409);
        for (JsonNode c : read(a, "/cattle?size=50").path("items"))
            if (c.path("barnId").asText().equals(barnB)) move(a, c.path("id").asText(), barnA);
        JsonNode one = call(write(delete("/production-batches/" + lot + "/barns/" + barnB), a), null, 200);
        assertThat(one.path("barnIds")).hasSize(1);
        call(write(delete("/production-batches/" + lot + "/barns/" + barnA), a), null, 409);
        // The freed barn may hold another lot; a finished lot frees all its barns.
        call(write(put("/production-batches/" + other + "/barns/" + barnB), a), null, 200);
        call(write(patch("/production-batches/" + other), a), Map.of("status", "COMPLETED"), 200);
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where production_batch_id=?", Long.class, UUID.fromString(other))).isZero();
    }

    // ---------------------------------------------------------------- helpers

    String barn(Actor a, String name, String purpose) throws Exception {
        var body = new HashMap<String, Object>(Map.of("name", name, "capacity", 20));
        if (purpose != null) body.put("layout", Map.of("purpose", purpose, "layoutType", "GROUP"));
        return call(write(post("/barns"), a), body, 201).path("id").asText();
    }

    String lot(Actor a, String name, String barn) throws Exception {
        return call(write(post("/production-batches"), a), Map.of("name", name, "startDate", "2026-01-01", "barnId", barn), 201)
                .path("id").asText();
    }

    Map<String, Object> body(Map<String, Object> extra) {
        var b = new HashMap<String, Object>(Map.of("code", "L" + UUID.randomUUID().toString().substring(0, 8), "breed", "Lai Sind",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        b.putAll(extra);
        return b;
    }

    String cow(Actor a, Map<String, Object> extra) throws Exception {
        return call(write(post("/cattle"), a), body(extra), 201).path("id").asText();
    }

    void move(Actor a, String id, String barn) throws Exception {
        moves++;
        call(write(post("/cattle/" + id + "/movements"), a),
                Map.of("toBarnId", barn, "movedAt", "2026-01-%02dT10:00:00".formatted(moves + 1), "reason", "Allocation"), 201);
    }

    String lotOf(Actor a, String id) throws Exception {
        return read(a, "/cattle/" + id).path("productionBatchId").asText();
    }

    int headsOn(Actor a, String lot) throws Exception {
        for (JsonNode i : read(a, "/care-plans/day?date=2026-01-05").path("items"))
            if (i.path("productionBatchId").asText().equals(lot)) return i.path("heads").asInt();
        throw new AssertionError("No plan item for the lot");
    }

    static Map<String, Object> template() {
        return Map.of("name", "Vỗ béo", "lengthDays", 40, "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)),
                "tasks", List.of(Map.of("kind", "FEED", "title", "Cho ăn", "time", "06:00", "durationMinutes", 30, "fromDay", 1, "toDay", 40)));
    }

    Actor owner() throws Exception {
        String n = "lotb_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()));
        owners.add(a);
        return a;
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
