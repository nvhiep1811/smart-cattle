package com.smartcattle.core_service.integration.operations.vaccination;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.flyway.default-schema=attachment_a1_verify",
        "spring.jpa.properties.hibernate.default_schema=attachment_a1_verify",
        "spring.datasource.hikari.schema=attachment_a1_verify"
})
abstract class VaccinationVerificationFixture {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) {}
    private final List<Actor> owners = new ArrayList<>();

    Actor owner() throws Exception {
        String name = "verification_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(request -> {request.setRemoteAddr(name); return request;}),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        Actor actor = new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        owners.add(actor);
        return actor;
    }
    Actor worker(Actor owner) throws Exception {
        Actor actor = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), actor.user());
        return new Actor(actor.token(), owner.farm(), actor.user());
    }
    UUID membership(Actor actor) {
        return jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, actor.farm(), actor.user());
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm())
                .with(http->{http.setRemoteAddr("vaccination_fixture_"+actor.user());return http;});
    }
    JsonNode call(MockHttpServletRequestBuilder request, Object body, int code) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor actor, String path, Object body, int code) throws Exception {
        return call(as(post(path), actor).header("Idempotency-Key", UUID.randomUUID()), body, code);
    }
    JsonNode read(Actor actor, String path) throws Exception {return call(as(get(path), actor), null, 200);}
    UUID cattle(Actor actor) throws Exception {
        return UUID.fromString(write(actor, "/cattle", Map.of("code", "V" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText());
    }
    UUID schedule(Actor owner, UUID cattle, Actor assigned) throws Exception {
        var body = new HashMap<String, Object>(Map.of("targetScope", "CATTLE", "cattleIds", List.of(cattle),
                "vaccineName", "Vaccine A", "preventedDisease", "Disease A", "plannedDosage", "2 ml", "scheduledDate", "2026-01-02",
                "scheduledTime","09:00","durationMinutes",30));
        if (assigned != null) body.put("assignedMembershipId", membership(assigned));
        return UUID.fromString(write(owner, "/vaccination-schedules", body, 201).path("id").asText());
    }
    Map<String, Object> actual(UUID cattle) {
        return new HashMap<>(Map.of("cattleId", cattle, "vaccineName", "Vaccine A", "dosage", "2 ml",
                "vaccinatedAt", "2026-01-02T10:00:00", "vaccineLot", "LOT-1", "reaction", "None"));
    }
    Map<String, Object> session(UUID schedule, UUID assignee) {
        var body = new HashMap<String, Object>(Map.of("productCode", "VACCINE-A", "vaccineName", "Vaccine A", "doseDefinition", "2 ml"));
        if (schedule != null) body.put("scheduleId", schedule);
        if (assignee != null) body.put("assignedMembershipId", assignee);
        return body;
    }
    JsonNode open(Actor actor, JsonNode session) throws Exception {
        return write(actor, "/vaccination-execution-sessions/" + session.path("id").asText() + "/open",
                Map.of("expectedVersion", session.path("version").asLong()), 200);
    }
    JsonNode verification(Actor actor, UUID record) throws Exception {
        return read(actor, "/vaccination-records/verification?recordIds=" + record).path(record.toString());
    }
    @AfterEach void cleanup() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("attachment_a1_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor actor : owners) {
                jdbc.update("DELETE FROM email_outbox WHERE idempotency_key LIKE ?", "vaccination:"+actor.farm()+":%");
                // Exact fixture farms only: canonical delivery children precede recipient/source cleanup.
                jdbc.update("DELETE FROM notification_deliveries WHERE farm_id=?", actor.farm());
                jdbc.update("DELETE FROM notifications WHERE farm_id=?", actor.farm());
                jdbc.update("DELETE FROM notification_events WHERE farm_id=?", actor.farm());
                jdbc.update("DELETE FROM notification_preferences WHERE farm_membership_id IN (SELECT id FROM farm_memberships WHERE farm_id=?)",actor.farm());
                jdbc.update("UPDATE work_tasks SET time_slot_id=NULL,execution_round_id=NULL,planned_starts_at=NULL,planned_ends_at=NULL,timing_state='UNSCHEDULED' WHERE farm_id=?",actor.farm());
                for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))
                    jdbc.update("DELETE FROM "+table+" WHERE farm_id=?",actor.farm());
                for (String table : List.of("vaccination_review_decisions","vaccination_reviewer_events","vaccination_session_resolutions",
                        "vaccination_session_reviewers","vaccination_review_samples", "vaccination_review_cohort_records", "vaccination_review_cohorts",
                        "vaccine_material_confirmations", "vaccine_record_allocations", "vaccine_material_movements",
                        "vaccine_session_lots", "vaccine_lots", "vaccination_execution_record_links", "vaccination_execution_events", "notifications",
                        "feed_completeness_confirmations", "batch_feed_revisions", "cattle_batch_memberships", "expense_records",
                        "operations_audit_logs", "work_tasks", "vaccination_records", "vaccination_execution_sessions", "vaccination_targets",
                        "vaccination_schedules", "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "attachment_a1_verify." + table)))
                        jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", actor.farm());
                }
                jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=?", actor.farm());
                jdbc.update("DELETE FROM sync_farm_counters WHERE farm_id=?", actor.farm());
                jdbc.update("DELETE FROM farms WHERE id=?", actor.farm());
            }
            owners.forEach(actor -> jdbc.update("DELETE FROM users WHERE id=?", actor.user()));
        });
    }
}
