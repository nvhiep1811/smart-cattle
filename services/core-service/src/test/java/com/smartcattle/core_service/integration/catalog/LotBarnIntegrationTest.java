package com.smartcattle.core_service.integration.catalog;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.flyway.default-schema=lot_barn_verify",
        "spring.jpa.properties.hibernate.default_schema=lot_barn_verify", "spring.datasource.hikari.schema=lot_barn_verify"})
@AutoConfigureMockMvc
class LotBarnIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token, UUID farm, UUID user) { }
    int moves;

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void aLotPlacedInABarnTakesTheAnimalsAlreadyThere() throws Exception {
        Actor a = owner();
        String barn = barn(a, "Chuồng A", null);
        String one = cow(a, Map.of("barnId", barn)), two = cow(a, Map.of("barnId", barn));
        UUID unplaced = existingLot(jdbc, a.farm(), "Lô T11", "2026-01-01");
        JsonNode lot = call(write(put("/production-batches/" + unplaced + "/barns/" + barn), a), null, 200);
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
    void movingKeepsTheLotAcrossIsolationAndAnEmptyBarnAndRejectsOtherLots() throws Exception {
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

        assertThat(lotB).isNotEqualTo(lotA);
        rejectedMove(a, id, barnB);
        assertThat(read(a, "/cattle/" + id).path("barnId").asText()).isEqualTo(barnA);
        assertThat(lotOf(a, id)).isEqualTo(lotA);
        move(a, id, plain);
        assertThat(lotOf(a, id)).isEqualTo(lotA);
        assertThat(read(a, "/production-batches/" + lotA).path("barnIds")).hasSize(2);
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where cattle_id=?", Long.class, UUID.fromString(id)))
                .isEqualTo(1);
    }

    @Test
    void aBarnHoldsOneRunningLotAndIsolationHoldsNone() throws Exception {
        Actor a = owner();
        String barn = barn(a, "Chuồng A", null), sick = barn(a, "Chuồng cách ly", "ISOLATION");
        String lot = lot(a, "Lô T11", barn);
        // An unplaced legacy lot is placed later; a finished lot frees its barn.
        String later = existingLot(jdbc, a.farm(), "Lô T12", "2026-01-01").toString();
        call(write(put("/production-batches/" + later + "/barns/" + barn), a), null, 409);
        call(write(put("/production-batches/" + later + "/barns/" + sick), a), null, 400);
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
        JsonNode one = read(a, "/production-batches/" + lot);
        assertThat(one.path("barnIds")).hasSize(1);
        call(write(delete("/production-batches/" + lot + "/barns/" + barnA), a), null, 409);
        // The freed barn may hold another lot; a finished lot frees all its barns.
        call(write(put("/production-batches/" + other + "/barns/" + barnB), a), null, 200);
        call(write(patch("/production-batches/" + other), a), Map.of("status", "COMPLETED"), 200);
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where production_batch_id=?", Long.class, UUID.fromString(other))).isZero();
    }

    @Test
    void aBarnWithUnassignedCattleRejectsTheMove() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), borrowed = barn(a, "Borrowed", null);
        String lot = lot(a, "Source lot", home);
        String id = cow(a, Map.of("barnId", home));
        cow(a, Map.of("barnId", borrowed));
        rejectedMove(a, id, borrowed);
        assertThat(lotOf(a, id)).isEqualTo(lot);
    }

    @Test
    void movingTheLastCowReleasesThePrimaryBarnAndOverviewShowsItsNewOwner() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), other = barn(a, "Other", null), isolated = barn(a, "Isolation", "ISOLATION");
        String lot = lot(a, "Source lot", home);
        String id = cow(a, Map.of("barnId", home));
        move(a, id, other);
        var snapshot = read(a, "/production-batches/" + lot);
        assertThat(snapshot.path("barnId").asText()).isEqualTo(other);
        assertThat(snapshot.path("barnIds")).hasSize(1);
        var overview = read(a, "/barns/overview");
        assertThat(summary(overview, other).path("lotId").asText()).isEqualTo(lot);
        assertThat(summary(overview, home).path("lotId").isNull()).isTrue();
        assertThat(summary(overview, isolated).path("lotId").isNull()).isTrue();
        assertThat(summary(overview, home).path("intakePending").isBoolean()).isTrue();
        assertThat(summary(overview, home).path("intakePending").asBoolean()).isFalse();
    }

    @Test
    void saleAndExitReleaseBarnsAndTheLastExitCompletesTheLot() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), sale = barn(a, "Sale", null), exit = barn(a, "Exit", null);
        String lot = lot(a, "Source lot", home);
        for (String extra : List.of(sale, exit))
            call(write(put("/production-batches/" + lot + "/barns/" + extra), a), null, 200);
        String kept = cow(a, Map.of("barnId", home));
        String sold = cow(a, Map.of("barnId", sale));
        String exited = cow(a, Map.of("barnId", exit));
        String preview = call(write(post("/sale-transactions/preview"), a), Map.of("soldAt", "2026-09-01T10:00:00",
                "items", List.of(Map.of("cattleId", sold, "actualWeightKg", 300, "pricePerKg", 85000))), 201).path("id").asText();
        call(write(post("/sale-transactions/confirm"), a), Map.of("previewId", preview), 201);
        assertThat(read(a, "/production-batches/" + lot).path("barnIds")).hasSize(2);
        for (String id : List.of(exited, kept)) {
            call(write(post("/cattle-exits"), a), Map.of("cattleId", id, "exitType", "DEATH",
                    "exitedAt", "2026-09-01T10:00:00", "reason", "Recorded exit"), 201);
            assertThat(read(a, "/production-batches/" + lot).path("barnIds")).hasSize(id.equals(exited) ? 1 : 0);
        }
        assertThat(read(a, "/production-batches/" + lot).path("status").asText()).isEqualTo("COMPLETED");
    }

    private JsonNode summary(JsonNode overview, String barn) {
        for (JsonNode row : overview.path("barns")) if (row.path("id").asText().equals(barn)) return row;
        throw new AssertionError("Missing barn " + barn);
    }

    private void rejectedMove(Actor a, String id, String barn) throws Exception {
        var request = write(post("/cattle/" + id + "/movements"), a).contentType("application/json")
                .content(json.writeValueAsString(Map.of("toBarnId", barn, "movedAt", "2026-01-20T10:00:00", "reason", "Allocation")));
        String response = mvc.perform(request).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(response).path("code").asText()).isEqualTo("BARN_HELD_BY_OTHER_LOT");
    }

    @Test
    void ownerMovesFourCattleWithinOneLotAndReplaysTheSameMovements() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null);
        String target = call(write(post("/barns"), a), Map.of("name", "Target",
                "layout", Map.of("layoutType", "PEN", "rowCount", 2, "slotsPerRow", 3)), 201).path("id").asText();
        String lot = lot(a, "Source lot", home);
        call(write(put("/production-batches/" + lot + "/barns/" + target), a), null, 200);
        var cattle = new java.util.ArrayList<String>();
        for (int i = 0; i < 4; i++) cattle.add(cow(a, Map.of("barnId", home)));
        var body = moveGroup(cattle, target);
        call(as(post("/cattle/movements"), a), body, 400);
        String key = UUID.randomUUID().toString();
        var result = call(as(post("/cattle/movements"), a).header("Idempotency-Key", key), body, 201);
        assertThat(result.findValuesAsText("cattleId")).containsExactlyElementsOf(cattle);
        assertThat(result.findValuesAsText("toBarnId")).containsOnly(target);
        assertThat(result.findValuesAsText("toSlotNo")).containsExactly("1", "2", "3", "4");
        assertThat(result.findValuesAsText("reason")).allMatch(reason -> !reason.isBlank());
        assertThat(result).hasSize(4);
        assertThat(call(as(post("/cattle/movements"), a).header("Idempotency-Key", key), body, 201)).isEqualTo(result);
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where farm_id=?", Long.class, a.farm())).isEqualTo(4);
        for (String id : cattle) assertThat(lotOf(a, id)).isEqualTo(lot);
    }

    @Test
    void movingTheGroupToAnEmptyBarnClaimsItAndReleasesTheOldBarn() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), target = barn(a, "Target", null), isolation = barn(a, "Isolation", "ISOLATION");
        String lot = lot(a, "Source lot", home);
        var cattle = List.of(cow(a, Map.of("barnId", home)), cow(a, Map.of("barnId", home)));
        call(write(post("/cattle/movements"), a), moveGroup(cattle, target), 201);
        var batches = read(a, "/production-batches/" + lot);
        assertThat(batches.path("barnId").asText()).isEqualTo(target);
        assertThat(batches.path("barnIds")).hasSize(1);

        Actor worker = owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), a.farm(), worker.user());
        var fieldActor = new Actor(worker.token(), a.farm(), worker.user());
        var barns = read(fieldActor, "/barns").path("items");
        assertThat(barnRow(barns, target).path("lotId").asText()).isEqualTo(lot);
        for (String barn : List.of(home, isolation)) {
            assertThat(barnRow(barns, barn).path("lotId").isNull()).isTrue();
            assertThat(barnRow(barns, barn).path("intakePending").isBoolean()).isTrue();
            assertThat(barnRow(barns, barn).path("intakePending").asBoolean()).isFalse();
        }
        call(write(post("/cattle/movements"), fieldActor), moveGroup(cattle, home), 403);
    }

    @Test
    void invalidGroupMovesLeaveEveryCowInPlace() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), taken = barn(a, "Taken", null);
        String small = call(write(post("/barns"), a), Map.of("name", "Small", "capacity", 1), 201).path("id").asText();
        String spare = barn(a, "Spare", null);
        lot(a, "Source lot", home);
        lot(a, "Other lot", taken);
        String first = cow(a, Map.of("barnId", home)), second = cow(a, Map.of("barnId", home));
        String foreign = cow(a, Map.of("barnId", taken));
        var group = List.of(first, second);
        call(write(post("/cattle/movements"), a), moveGroup(List.of(first, foreign), spare), 400);
        call(write(post("/cattle/movements"), a), moveGroup(List.of(first, first), spare), 400);

        var conflicting = write(post("/cattle/movements"), a).contentType("application/json")
                .content(json.writeValueAsString(moveGroup(group, taken)));
        String response = mvc.perform(conflicting).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(response).path("code").asText()).isEqualTo("BARN_HELD_BY_OTHER_LOT");
        call(write(post("/cattle/movements"), a), moveGroup(group, small), 409);
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where farm_id=?", Long.class, a.farm())).isZero();

        call(write(post("/cattle/" + second + "/movements"), a),
                Map.of("toBarnId", spare, "movedAt", "2026-02-01T08:00:00", "reason", "Move"), 201);
        call(write(post("/cattle/movements"), a), moveGroup(group, small), 400);
        assertThat(read(a, "/cattle/" + first).path("barnId").asText()).isEqualTo(home);
        assertThat(read(a, "/cattle/" + second).path("barnId").asText()).isEqualTo(spare);
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where farm_id=?", Long.class, a.farm())).isEqualTo(1);
    }

    @Test
    void aFailureWritingTheSecondMovementRollsBackTheFirstAndTheBarnClaim() throws Exception {
        Actor a = owner();
        String home = barn(a, "Home", null), target = barn(a, "Target", null);
        String lot = lot(a, "Source lot", home);
        String first = cow(a, Map.of("barnId", home)), second = cow(a, Map.of("barnId", home));
        var request = moveGroup(List.of(first, second), target);
        String key = UUID.randomUUID().toString();
        String constraint = "test_group_move_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table cattle_movement_records add constraint " + constraint
                + " check (cattle_id <> '" + UUID.fromString(second) + "'::uuid)");
        try {
            call(as(post("/cattle/movements"), a).header("Idempotency-Key", key), request, 409);
            assertThat(read(a, "/cattle/" + first).path("barnId").asText()).isEqualTo(home);
            assertThat(read(a, "/cattle/" + second).path("barnId").asText()).isEqualTo(home);
            assertThat(read(a, "/production-batches/" + lot).path("barnIds")).hasSize(1);
            assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where farm_id=?", Long.class, a.farm())).isZero();
        } finally {
            jdbc.execute("alter table cattle_movement_records drop constraint " + constraint);
        }
        assertThat(call(as(post("/cattle/movements"), a).header("Idempotency-Key", key), request, 201)).hasSize(2);
    }

    private Map<String, Object> moveGroup(List<String> cattle, String barn) {
        return Map.of("cattleIds", cattle, "toBarnId", barn, "movedAt", "2026-01-20T10:00:00");
    }

    private JsonNode barnRow(JsonNode rows, String barn) {
        for (JsonNode row : rows) if (row.path("id").asText().equals(barn)) return row;
        throw new AssertionError("Missing barn " + barn);
    }

    // ---------------------------------------------------------------- helpers

    String barn(Actor a, String name, String purpose) throws Exception {
        var body = new HashMap<String, Object>(Map.of("name", name, "capacity", 20));
        if (purpose != null) body.put("layout", Map.of("purpose", purpose, "layoutType", "GROUP"));
        return call(write(post("/barns"), a), body, 201).path("id").asText();
    }

    String lot(Actor a, String name, String barn) throws Exception {
        return existingLot(jdbc, a.farm(), name, LocalDate.of(2026, 1, 1), null, UUID.fromString(barn)).toString();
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
