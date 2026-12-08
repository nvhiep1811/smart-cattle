package com.smartcattle.core_service.integration.catalog;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Deleting a lot created by mistake: only an unused one, releasing its barns and leaving a sync tombstone. */
@SpringBootTest
@AutoConfigureMockMvc
class LotDeleteIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token, UUID farm, UUID user) { }

    @Test
    void ownerCannotCreateAnEmptyLotThroughThePublicCollection() throws Exception {
        Actor a = owner();
        String barnId = barn(a, "Chuồng trống");
        call(as(post("/production-batches"), a),
                Map.of("name", "Lô trống", "startDate", "2026-01-01", "barnId", barnId), 405);
        assertThat(jdbc.queryForObject("select count(*) from production_batches where farm_id=?", Long.class, a.farm()))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where barn_id=?::uuid", Long.class, barnId))
                .isZero();
    }

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void anUnusedLotIsDeletedReleasesItsBarnAndLeavesATombstone() throws Exception {
        Actor a = owner();
        String barnId = barn(a, "Chuồng X");
        String lotId = lot(a, "Vỗ béo · tạo nhầm", barnId);
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where barn_id=?::uuid", Long.class, barnId))
                .isEqualTo(1);

        var deleted = call(as(delete("/production-batches/" + lotId), a), null, 200);
        assertThat(deleted.path("id").asText()).isEqualTo(lotId);
        assertThat(deleted.path("name").asText()).isEqualTo("Vỗ béo · tạo nhầm");
        call(as(get("/production-batches/" + lotId), a), null, 404);
        assertThat(jdbc.queryForObject("select count(*) from production_batches where id=?::uuid", Long.class, lotId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where barn_id=?::uuid", Long.class, barnId)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from sync_change_logs
                where farm_id=? and entity_type='PRODUCTION_BATCH' and entity_id=?::uuid and operation='DELETE' and payload is null
                """, Long.class, a.farm(), lotId)).isEqualTo(1);

        // Once the mistaken lot is deleted, the barn is free again to accept a new lot.
        String replacement = lot(a, "Brahman · mới", barnId);
        assertThat(replacement).isNotBlank();
    }

    @Test
    void aLotWithCattleOrHistoryIsKeptSoItCanBeCompletedInstead() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng A");
        String barnB = barn(a, "Chuồng B");
        String lotId = lot(a, "Lô có bò", barnA);
        String cowId = cattle(a, barnA);

        // Active cattle prevents both deletion and completion.
        call(as(delete("/production-batches/" + lotId), a), null, 409);
        call(as(patch("/production-batches/" + lotId), a), Map.of("status", "COMPLETED"), 409);

        // Moving the cow keeps it in its lot, so completion is still blocked.
        call(as(post("/cattle/" + cowId + "/movements"), a),
                Map.of("toBarnId", barnB, "movedAt", "2026-02-01T08:00:00", "reason", "Chuyển chuồng"), 201);
        call(as(patch("/production-batches/" + lotId), a), Map.of("status", "COMPLETED"), 409);

        // The last exit completes the lot. Its cattle history still prevents deletion.
        call(as(post("/cattle-exits"), a), Map.of("cattleId", cowId, "exitType", "DEATH",
                "exitedAt", "2026-02-02T08:00:00", "reason", "Recorded exit"), 201);
        call(as(delete("/production-batches/" + lotId), a), null, 409);
        var completed = call(as(get("/production-batches/" + lotId), a), null, 200);
        assertThat(completed.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where farm_id=? and production_batch_id=?::uuid",
                Long.class, a.farm(), lotId)).isZero();
    }

    @Test
    void aLotWithExpenseOrNonCancelledWorkCannotBeDeleted() throws Exception {
        Actor a = owner();
        String barnA = barn(a, "Chuồng chi phí");
        String lotWithExpense = lot(a, "Lô chi phí", barnA);
        jdbc.update("""
                insert into expense_records(id,farm_id,category,incurred_date,amount,description,status,production_batch_id,created_by)
                values (?,?, 'FEED', ?, ?, 'Chi phí cám', 'ACTIVE', ?::uuid, ?)
                """, UUID.randomUUID(), a.farm(), LocalDate.of(2026, 2, 1), new BigDecimal("500000"), lotWithExpense, a.user());
        call(as(delete("/production-batches/" + lotWithExpense), a), null, 409);

        String barnB = barn(a, "Chuồng phiếu bán");
        String lotWithSalePlan = lot(a, "Lô chờ bán", barnB);
        jdbc.update("""
                insert into sale_plans(id,farm_id,name,expected_sale_date,status,created_by,production_batch_id)
                values (?,?, 'Phiếu bán 1', ?, 'PLANNED', ?, ?::uuid)
                """, UUID.randomUUID(), a.farm(), LocalDate.of(2026, 3, 1), a.user(), lotWithSalePlan);
        // Open sale plan blocks both delete and manual completion.
        call(as(delete("/production-batches/" + lotWithSalePlan), a), null, 409);
        call(as(patch("/production-batches/" + lotWithSalePlan), a), Map.of("status", "COMPLETED"), 409);
    }

    @Test
    void onlyTheOwnerOfTheFarmCanDelete() throws Exception {
        Actor a = owner();
        String barnId = barn(a, "Chuồng Z");
        String lotId = lot(a, "Lô Z", barnId);
        call(as(delete("/production-batches/" + lotId), worker(a)), null, 403);
        call(as(delete("/production-batches/" + lotId), owner()), null, 404);
        assertThat(jdbc.queryForObject("select count(*) from production_batches where id=?::uuid", Long.class, lotId)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    Actor owner() throws Exception {
        String n = "lotdel_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()));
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

    String barn(Actor a, String name) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "capacity", 10), 201).path("id").asText();
    }

    String lot(Actor a, String name, String barnId) throws Exception {
        return existingLot(jdbc, a.farm(), name, LocalDate.of(2026, 1, 1), null, UUID.fromString(barnId)).toString();
    }

    String cattle(Actor a, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", "C" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY", "barnId", barn));
        return call(as(post("/cattle"), a), c, 201).path("id").asText();
    }
}
