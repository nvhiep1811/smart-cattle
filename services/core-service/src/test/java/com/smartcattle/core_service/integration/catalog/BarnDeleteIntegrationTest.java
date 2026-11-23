package com.smartcattle.core_service.integration.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Deleting a barn created by mistake: only an unused one, by its owner, leaving a sync tombstone. */
@SpringBootTest(properties = {"spring.flyway.default-schema=barn_layout_verify",
        "spring.jpa.properties.hibernate.default_schema=barn_layout_verify",
        "spring.datasource.hikari.schema=barn_layout_verify"})
@AutoConfigureMockMvc
class BarnDeleteIntegrationTest {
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
    void anUnusedBarnIsDeletedAndLeavesATombstone() throws Exception {
        Actor a = owner();
        String id = barn(a, "Chuồng tạo nhầm");

        var deleted = call(as(delete("/barns/" + id), a), null, 200);
        assertThat(deleted.path("id").asText()).isEqualTo(id);
        assertThat(deleted.path("name").asText()).isEqualTo("Chuồng tạo nhầm");
        call(as(get("/barns/" + id), a), null, 404);
        assertThat(jdbc.queryForObject("select count(*) from barns where id=?::uuid", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from sync_change_logs
                where farm_id=? and entity_type='BARN' and entity_id=?::uuid and operation='DELETE' and payload is null
                """, Long.class, a.farm(), id)).isEqualTo(1);
    }

    @Test
    void aBarnWithCattleOrHistoryIsKeptSoItCanBePausedInstead() throws Exception {
        Actor a = owner();
        String occupied = barn(a, "Có bò");
        String cow = cattle(a, occupied);
        call(as(delete("/barns/" + occupied), a), null, 409);

        // Moving the only animal out empties the barn, but its movement history still points at it.
        String other = barn(a, "Chuồng khác");
        call(as(post("/cattle/" + cow + "/movements"), a),
                Map.of("toBarnId", other, "movedAt", "2026-02-01T08:00:00", "reason", "Dồn chuồng"), 201);
        assertThat(read(a, "/barns/" + occupied).path("occupancy").asLong()).isZero();
        call(as(delete("/barns/" + occupied), a), null, 409);
        assertThat(jdbc.queryForObject("select count(*) from barns where id=?::uuid", Long.class, occupied)).isEqualTo(1);
    }

    @Test
    void onlyTheOwnerOfTheFarmCanDelete() throws Exception {
        Actor a = owner();
        String id = barn(a, "Chuồng B");
        call(as(delete("/barns/" + id), worker(a)), null, 403);
        // Another farm's owner cannot reach it through their own farm.
        call(as(delete("/barns/" + id), owner()), null, 404);
        assertThat(jdbc.queryForObject("select count(*) from barns where id=?::uuid", Long.class, id)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    Actor owner() throws Exception {
        String n = "barndel_" + UUID.randomUUID().toString().replace("-", "");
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

    String barn(Actor a, String name) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "capacity", 10), 201).path("id").asText();
    }

    String cattle(Actor a, String barn) throws Exception {
        var c = new HashMap<String, Object>(Map.of("code", "C" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY", "barnId", barn));
        return call(as(post("/cattle"), a), c, 201).path("id").asText();
    }
}
