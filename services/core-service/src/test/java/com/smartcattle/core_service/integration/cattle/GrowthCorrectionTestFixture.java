package com.smartcattle.core_service.integration.cattle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class GrowthCorrectionTestFixture {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    private final List<Actor> fixtures = new ArrayList<>();
    record Actor(String token, UUID farm, UUID user) { }

    Actor owner() throws Exception {
        String name = "gc_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        var actor = new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        fixtures.add(actor);
        return actor;
    }
    Actor worker(Actor owner) throws Exception {
        Actor account = owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), account.user());
        return new Actor(account.token(), owner.farm(), account.user());
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm())
                .with(r -> { r.setRemoteAddr(actor.user().toString()); return r; });
    }
    JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        var response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("data");
    }
    UUID cattle(Actor owner) throws Exception {
        return cattle(owner,null);
    }
    UUID cattle(Actor owner, UUID batch) throws Exception {
        var body = new HashMap<String,Object>(Map.of("code", "C_" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        if(batch!=null) body.put("productionBatchId",batch);
        return UUID.fromString(call(as(post("/cattle"), owner).header("Idempotency-Key", UUID.randomUUID()), body, 201).path("id").asText());
    }
    UUID growth(Actor actor, UUID cattle, String at, int weight) throws Exception {
        return UUID.fromString(call(as(post("/cattle/" + cattle + "/growth-records"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("measuredAt", at, "weightKg", weight, "note", "original"), 201).path("id").asText());
    }
    String route(UUID cattle, UUID growth) { return "/cattle/" + cattle + "/growth-records/" + growth; }
    Map<String, Object> correction(String at, Object weight, long version) {
        var body = new HashMap<String, Object>();
        body.put("measuredAt", at); body.put("weightKg", weight); body.put("expectedVersion", version);
        body.put("reason", "  Correct scale reading  "); body.put("note", null);
        return body;
    }
    JsonNode correct(Actor actor, UUID cattle, UUID growth, String key, Object body, int expected) throws Exception {
        return call(as(patch(route(cattle, growth)), actor).header("Idempotency-Key", key), body, expected);
    }
    int count(String table, UUID farm) {
        return jdbc.queryForObject("select count(*) from " + table + " where farm_id=?", Integer.class, farm);
    }
    @AfterEach void cleanupOwnedFixtures() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("growth_correction_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : fixtures) {
                jdbc.update("delete from sync_devices where farm_membership_id in (select id from farm_memberships where farm_id=?)",a.farm());
                // RED runs before the additive migration exists.
                if (jdbc.queryForObject("select to_regclass('growth_record_corrections') is not null", Boolean.class))
                    jdbc.update("delete from growth_record_corrections where farm_id=?", a.farm());
                for (String table : List.of("feed_completeness_confirmations", "batch_feed_revisions", "cattle_batch_memberships",
                        "operations_audit_logs", "expense_records", "daily_feed_logs", "feed_types", "cattle_command_receipts", "cattle_audit_logs", "growth_records",
                        "cattle_movement_records", "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions",
                        "farm_memberships", "sync_change_logs", "sync_farm_counters"))
                    jdbc.update("delete from " + table + " where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
            }
            for (Actor a : fixtures) jdbc.update("delete from users where id=?", a.user());
        });
    }
}
