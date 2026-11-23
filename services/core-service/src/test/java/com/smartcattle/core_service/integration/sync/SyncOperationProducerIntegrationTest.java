package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"app.r2.endpoint=","app.r2.access-key=","app.r2.secret-key=","app.r2.bucket="})
@AutoConfigureMockMvc
class SyncOperationProducerIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    record Actor(String token, UUID farm, UUID user) { }
    private final List<Actor> actors = new ArrayList<>();

    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor actor : actors) {
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",actor.farm());
                for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))jdbc.update("delete from "+table+" where farm_id=?",actor.farm());
                for (String table : List.of("sync_change_logs", "sync_farm_counters", "sync_push_receipts",
                        "notifications", "notification_deliveries", "notification_events",
                        "feed_completeness_confirmations", "batch_feed_revisions",
                        "expense_records", "work_tasks", "vaccination_records", "vaccination_targets", "vaccination_schedules", "care_records",
                        "care_schedules", "daily_feed_logs", "feeding_schedules", "feed_types",
                        "operations_audit_logs", "cattle_command_receipts", "cattle_audit_logs",
                        "growth_records", "cattle_movement_records", "cattle_intake_records", "cattle_batch_memberships", "cattle",
                        "barns", "production_batches", "farm_subscriptions")) {
                    jdbc.update("delete from " + table + " where farm_id=?", actor.farm());
                }
                jdbc.update("delete from sync_devices where user_id=?", actor.user());
                jdbc.update("delete from farm_memberships where farm_id=?", actor.farm());
                jdbc.update("delete from farms where id=?", actor.farm());
            }
            for (Actor actor : actors) jdbc.update("delete from users where id=?", actor.user());
        });
    }

    Actor owner() throws Exception {
        String username = "opprod_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = call(post("/test/farms").with(request -> {
            request.setRemoteAddr(username);
            return request;
        }), Map.of("username", username, "email", username + "@example.test",
                "password", "StrongPass!123", "farmName", username), 201);
        Actor actor = new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        actors.add(actor);
        return actor;
    }

    Actor worker(Actor owner) throws Exception {
        Actor account = owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), account.user());
        return new Actor(account.token(), owner.farm(), account.user());
    }

    JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).path("data");
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor, String key) {
        return request.header("Authorization", "Bearer " + actor.token())
                .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key);
    }

    long count(Actor actor, String type) {
        return jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and entity_type=?",
                Long.class, actor.farm(), type);
    }

    @Test void operationMutationsPublishAllowlistedEventsAndReplayDoesNotDuplicate() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID workerMembership = jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",
                UUID.class, owner.farm(), worker.user());
        String barn = call(as(post("/barns"), owner, "barn"), Map.of("name", "B1", "capacity", 10), 201)
                .path("id").asText();
        String cattle = call(as(post("/cattle"), owner, "cattle"), Map.of("code", "C1", "breed", "Brahman",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY", "barnId", barn), 201)
                .path("id").asText();
        String feedType = call(as(post("/feed-types"), owner, "feed-type"),
                Map.of("name", "Hay", "unit", "kg", "kgPerUnit", 1, "referencePrice", 25), 201).path("id").asText();
        String feedingSchedule = call(as(post("/feeding-schedules"), owner, "feed-schedule"), Map.of(
                "barnId", barn, "feedTypeId", feedType, "plannedQuantity", 2, "scheduledTime", "08:00:00",
                "startDate", "2026-09-20", "endDate", "2026-09-20", "frequency", "ONCE",
                "assignedMembershipId", workerMembership,"durationMinutes",30), 201).path("id").asText();
        call(as(post("/daily-feed-logs"), worker, "feed-log"), Map.of("barnId", barn, "feedTypeId", feedType,
                "scheduleId", feedingSchedule, "occurrenceAt", "2026-09-20T08:00:00", "actualQuantity", 2,
                "fedAt", "2026-09-20T08:30:00"), 201);

        String careSchedule = call(as(post("/care-schedules"), owner, "care-schedule"), Map.of("cattleId", cattle,
                "taskContent", "Inspect", "scheduledAt", "2026-09-20T09:00:00", "priority", "HIGH",
                "assignedMembershipId", workerMembership,"durationMinutes",30), 201).path("id").asText();
        call(as(post("/care-records"), worker, "care-record"), Map.of("cattleId", cattle, "scheduleId", careSchedule,
                "performedAt", "2026-09-20T09:30:00", "content", "Inspected", "result", "Healthy"), 201);

        String vaccinationSchedule = call(as(post("/vaccination-schedules"), owner, "vaccination-schedule"), Map.of(
                "targetScope", "CATTLE", "cattleIds", List.of(cattle), "vaccineName", "Vaccine A",
                "preventedDisease", "LSD", "plannedDosage", "2 ml", "scheduledDate", "2026-09-20",
                "assignedMembershipId", workerMembership,"scheduledTime","10:00","durationMinutes",30), 201).path("id").asText();
        String target = call(as(get("/vaccination-schedules/" + vaccinationSchedule + "/targets"), owner, "targets"), null, 200)
                .at("/items/0/id").asText();
        call(as(post("/vaccination-records"), worker, "vaccination-record"), Map.of("cattleId", cattle,
                "scheduleId", vaccinationSchedule, "targetId", target, "vaccineName", "Vaccine A", "dosage", "2 ml",
                "vaccinatedAt", "2026-09-20T10:00:00"), 201);

        assertThat(count(owner, "FEED_TYPE")).isEqualTo(1);
        assertThat(count(owner, "FEEDING_SCHEDULE")).isEqualTo(2);
        assertThat(count(owner, "DAILY_FEED_LOG")).isEqualTo(1);
        assertThat(count(owner, "CARE_SCHEDULE")).isEqualTo(2);
        assertThat(count(owner, "CARE_RECORD")).isEqualTo(1);
        assertThat(count(owner, "VACCINATION_SCHEDULE")).isEqualTo(2);
        assertThat(count(owner, "VACCINATION_TARGET")).isEqualTo(2);
        assertThat(count(owner, "VACCINATION_RECORD")).isEqualTo(1);
        assertThat(count(owner, "WORK_TASK")).isEqualTo(6);
        assertThat(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_type='FEED_TYPE' limit 1",
                String.class, owner.farm())).doesNotContain("referencePrice");
        assertThat(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_type='DAILY_FEED_LOG' limit 1",
                String.class, owner.farm())).doesNotContain("unitPrice", "costAmount");

        long beforeReplay = count(owner, "FEED_TYPE");
        JsonNode replayBody = call(as(post("/feed-types"), owner, "same-feed-type"),
                Map.of("name", "Silage", "unit", "kg", "kgPerUnit", 1, "referencePrice", 30), 201);
        assertThat(call(as(post("/feed-types"), owner, "same-feed-type"),
                Map.of("name", "Silage", "unit", "kg", "kgPerUnit", 1, "referencePrice", 30), 201)).isEqualTo(replayBody);
        assertThat(count(owner, "FEED_TYPE")).isEqualTo(beforeReplay + 1);
    }

    @Test void journalFailureRollsBackOperationAndCanRetryWithSameKey() throws Exception {
        Actor owner = owner();
        String constraint = "test_operation_producer_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table sync_change_logs add constraint " + constraint
                + " check (farm_id <> '" + owner.farm() + "'::uuid)");
        try {
            call(as(post("/feed-types"), owner, "operation-retry"),
                    Map.of("name", "Rollback", "unit", "kg", "kgPerUnit", 1, "referencePrice", 30), 409);
            assertThat(jdbc.queryForObject("select count(*) from feed_types where farm_id=?", Integer.class, owner.farm())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, owner.farm())).isZero();
        } finally {
            jdbc.execute("alter table sync_change_logs drop constraint " + constraint);
        }
        call(as(post("/feed-types"), owner, "operation-retry"),
                Map.of("name", "Rollback", "unit", "kg", "kgPerUnit", 1, "referencePrice", 30), 201);
        assertThat(count(owner, "FEED_TYPE")).isEqualTo(1);
    }
}
