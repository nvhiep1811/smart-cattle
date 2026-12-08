package com.smartcattle.core_service.integration.fieldrequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.fieldrequest.service.FieldRequestNotificationPublisher;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=field_request_verify",
        "spring.jpa.properties.hibernate.default_schema=field_request_verify",
        "spring.datasource.hikari.schema=field_request_verify"})
@AutoConfigureMockMvc
@Transactional
class FieldRequestIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired FieldRequestNotificationPublisher notifications;
    @Autowired OperationsClock clock;

    record Actor(UUID user, UUID farm, UUID member, String token) { }

    private Actor owner() throws Exception {
        String name = "fr_" + UUID.randomUUID().toString().replace("-", "");
        var data = json.readTree(mvc.perform(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID farm = UUID.fromString(data.at("/user/memberships/0/farmId").asText()), user = UUID.fromString(data.at("/user/id").asText());
        return new Actor(user, farm, jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?", UUID.class, farm, user),
                "Bearer " + data.path("token").asText());
    }

    private Actor worker(Actor owner) throws Exception {
        var identity = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')", member, owner.farm(), identity.user());
        return new Actor(identity.user(), owner.farm(), member, identity.token());
    }

    private JsonNode send(Actor a, MockHttpServletRequestBuilder r, Object body, int expected) throws Exception {
        String response = mvc.perform(r.header("Authorization", a.token()).header("X-Farm-Id", a.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).with(q -> { q.setRemoteAddr(a.user().toString()); return q; })
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    private UUID barn(Actor owner, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,10,'ACTIVE')", id, owner.farm(), name);
        return id;
    }

    private UUID cow(Actor owner, UUID barn) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("code", "FR-" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman", "sex", "MALE",
                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        body.put("barnId", barn);
        return UUID.fromString(send(owner, post("/cattle"), body, 201).path("id").asText());
    }

    private Map<String, Object> move(String type, UUID cow, UUID to) {
        return new HashMap<>(Map.of("type", type, "cattleIds", List.of(cow), "toBarnId", to, "reason", "Chuồng chật, bị chèn", "urgency", "NORMAL"));
    }

    private int notices(UUID user) {
        return jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and related_resource_type='FIELD_REQUEST'", Integer.class, user);
    }

    private void preferences(Actor actor, String channels) {
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                VALUES (?,?,'{WORK}',string_to_array(?,','),false,'Asia/Ho_Chi_Minh')
                ON CONFLICT(farm_membership_id) DO UPDATE SET channels=excluded.channels
                """, UUID.randomUUID(), actor.member(), channels);
    }

    private UUID supply(Actor worker) throws Exception {
        return UUID.fromString(send(worker, post("/field-requests"), Map.of("type", "SUPPLY", "reason", "Private stock note",
                "urgency", "URGENT", "supplyName", "Hay", "supplyQuantity", 10, "supplyUnit", "kg"), 201).path("id").asText());
    }

    @Test void pushOnlyRequestCreationHasOneOccurrenceAndDoesNotBackfillInboxOnReplay() throws Exception {
        var owner = owner(); var worker = worker(owner); preferences(owner, "PUSH");
        UUID request = supply(worker);
        preferences(owner, "IN_APP,PUSH");
        notifications.created(owner.farm(), request); notifications.created(owner.farm(), request);
        assertThat(notices(owner.user())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=?",
                Integer.class, owner.farm(), request)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, owner.farm())).containsExactly("PUSH");
    }

    @Test void urgentInboxKeepsSavedPriorityAndPublicationIsDeduplicated() throws Exception {
        var owner = owner(); var worker = worker(owner);
        UUID request = supply(worker);
        notifications.created(owner.farm(), request); notifications.created(owner.farm(), request);
        assertThat(notices(owner.user())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT priority FROM notifications WHERE farm_id=? AND related_resource_id=?",
                String.class, owner.farm(), request)).isEqualTo("HIGH");
    }

    @Test void workerCanSelectPushOnlyForAnOwnersDecision() throws Exception {
        var owner = owner(); var worker = worker(owner); preferences(worker, "PUSH");
        UUID request = supply(worker);
        send(owner, post("/field-requests/" + request + "/reject"), Map.of("expectedVersion", 0, "reason", "Chưa cần mua thêm"), 200);
        notifications.decided(owner.farm(), request);
        assertThat(notices(worker.user())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND recipient_user_id=? AND event_code='FIELD_REQUEST_DECIDED'",
                Integer.class, owner.farm(), worker.user())).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, owner.farm())).containsExactly("PUSH");
    }

    @Test void rejectionPreservesTheOwnersOriginalTextInsteadOfTranslatingIt() throws Exception {
        var owner = owner(); var worker = worker(owner);
        UUID request = supply(worker);
        send(owner, post("/field-requests/" + request + "/reject"), Map.of("expectedVersion", 0, "reason", "Chưa cần mua thêm"), 200);
        assertThat(jdbc.queryForObject("SELECT content FROM notifications WHERE farm_id=? AND recipient_user_id=? AND related_resource_id=?",
                String.class, owner.farm(), worker.user(), request)).isEqualTo("Chưa cần mua thêm");
    }

    @Test void corruptedCrossFarmRequesterBindingCannotControlAnotherMembershipsChannels() throws Exception {
        var owner = owner(); var worker = worker(owner); var foreign = owner();
        UUID request = supply(worker);
        jdbc.update("""
                UPDATE field_requests SET requester_membership_id=?,status='REJECTED',decision='REJECT',decision_note='Fixture',
                    decided_by=?,decided_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?
                """, foreign.member(), owner.user(), request);
        notifications.decided(owner.farm(), request);
        assertThat(notices(worker.user())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND recipient_user_id=?",
                Integer.class, owner.farm(), worker.user())).isZero();
    }

    @Test void pendingRequestIsNotAnOwnerDecisionAndCannotNotifyTheRequester() throws Exception {
        var owner = owner(); var worker = worker(owner);
        UUID request = supply(worker);
        notifications.decided(owner.farm(), request);
        assertThat(notices(worker.user())).isZero();
    }

    @Test
    void workerRequestOwnerAssignsThenRecordsWithTheCompletedTaskTime() throws Exception {
        var owner = owner();
        var worker = worker(owner);
        var other = worker(owner);
        UUID a = barn(owner, "A"), b = barn(owner, "B");
        UUID lot = existingLot(jdbc, owner.farm(), "Source lot", java.time.LocalDate.of(2026, 1, 1), null, a);
        UUID cow = cow(owner, a);

        JsonNode created = send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, b), 201);
        UUID id = UUID.fromString(created.path("id").asText());
        assertThat(created.path("status").asText()).isEqualTo("PENDING");
        assertThat(created.at("/cattle/0/fromBarnId").asText()).isEqualTo(a.toString());
        assertThat(created.path("toBarnName").asText()).isEqualTo("B");
        assertThat(notices(owner.user())).isEqualTo(1);

        assertThat(send(owner, get("/field-requests"), Map.of(), 200).at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(send(worker, get("/field-requests"), Map.of(), 200).at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(send(other, get("/field-requests"), Map.of(), 200).at("/page/totalElements").asLong()).isZero();
        send(other, get("/field-requests/" + id), Map.of(), 404);

        // Soon: a reviewed task opens from half an hour before its time.
        LocalDateTime scheduledAt = clock.now().plusMinutes(10).truncatedTo(ChronoUnit.MINUTES);
        String start = scheduledAt.toString();
        String end = scheduledAt.plusMinutes(30).toString();
        Map<String, Object> assign = Map.of("expectedVersion", 0, "assignedMembershipId", worker.member(), "scheduledAt", start, "busyUntil", end, "note", "Để gần máng");
        send(worker, post("/field-requests/" + id + "/assign"), assign, 403);
        send(owner, post("/field-requests/" + id + "/assign"), Map.of("expectedVersion", 7, "assignedMembershipId", worker.member(), "scheduledAt", start, "busyUntil", end), 409);
        UUID otherLot = existingLot(jdbc, owner.farm(), "Another lot", java.time.LocalDate.of(2026, 1, 1), null, b);
        send(owner, post("/field-requests/" + id + "/assign"), assign, 409);
        assertThat(send(owner, get("/field-requests/" + id), Map.of(), 200).path("status").asText()).isEqualTo("PENDING");
        send(owner, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/production-batches/" + otherLot),
                Map.of("status", "COMPLETED"), 200);
        JsonNode assigned = send(owner, post("/field-requests/" + id + "/assign"), assign, 200);
        assertThat(assigned.path("status").asText()).isEqualTo("ASSIGNED");
        UUID task = UUID.fromString(assigned.path("workTaskId").asText());
        assertThat(jdbc.queryForObject("select title from work_tasks where id=?", String.class, task)).startsWith("Chuyển ").endsWith(" sang B");

        // The assigned work is a move like any other: it names the barn and the cow, and waits for the owner.
        JsonNode spec = send(owner, get("/work-task-specs?taskIds=" + task), Map.of(), 200).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("move");
        assertThat(spec.path("toBarnId").asText()).isEqualTo(b.toString());

        send(owner, post("/field-requests/" + id + "/record"), Map.of("expectedVersion", 1), 409);
        long version = send(owner, get("/work-tasks/" + task), Map.of(), 200).path("version").asLong();
        send(worker, post("/work-tasks/" + task + "/start"), Map.of("expectedVersion", version), 200);
        String code = jdbc.queryForObject("select code from cattle where id=?", String.class, cow);
        send(worker, post("/work-tasks/" + task + "/evidence"), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)))), 200);
        String handedIn = send(worker, post("/work-tasks/" + task + "/hand-in"), Map.of(), 200).at("/review/handedInAt").asText();
        // Handed in: the worker's app shows it in B, the record keeps it in A until the owner accepts.
        assertThat(send(worker, get("/work-tasks/pending-moves"), Map.of(), 200).findValuesAsText("toBarnId")).containsExactly(b.toString());
        assertThat(jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, cow)).isEqualTo(a);

        send(owner, post("/work-tasks/" + task + "/review"), Map.of("decision", "ACCEPT"), 200);
        JsonNode recorded = send(owner, get("/field-requests/" + id), Map.of(), 200);
        assertThat(recorded.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(recorded.path("decision").asText()).isEqualTo("ASSIGN_TASK");
        LocalDateTime at = LocalDateTime.parse(handedIn);
        assertThat(LocalDateTime.parse(recorded.path("recordedMovedAt").asText())).isEqualTo(at);
        assertThat(jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, cow)).isEqualTo(b);
        assertThat(jdbc.queryForObject("select production_batch_id from cattle where farm_id=? and id=?",
                UUID.class, owner.farm(), cow)).isEqualTo(lot);
        assertThat(jdbc.queryForObject("select production_batch_id from lot_barns where farm_id=? and barn_id=?",
                UUID.class, owner.farm(), b)).isEqualTo(lot);
        assertThat(jdbc.queryForObject("select moved_at from cattle_movement_records where cattle_id=?", java.sql.Timestamp.class, cow).toLocalDateTime())
                .isEqualTo(at);
        assertThat(notices(worker.user())).isEqualTo(2);
        send(owner, post("/field-requests/" + id + "/record"), Map.of("expectedVersion", 2), 409);
    }

    @ParameterizedTest
    @CsvSource({"PLANNED,false", "PLANNED,true", "IN_PROGRESS,false", "IN_PROGRESS,true", "CANCELLED,false", "CANCELLED,true",
            "COMPLETED,false", "COMPLETED,true"})
    void assignedRequestCannotBypassUnfinishedOrUntimestampedTaskWithMovedAt(String taskStatus, boolean explicitTime) throws Exception {
        var owner = owner();
        var worker = worker(owner);
        UUID a = barn(owner, "A"), b = barn(owner, "B"), cow = cow(owner, a);
        UUID id = UUID.fromString(send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, b), 201).path("id").asText());
        LocalDateTime start = clock.now().plusDays(1).truncatedTo(ChronoUnit.HOURS);
        JsonNode assigned = send(owner, post("/field-requests/" + id + "/assign"), Map.of("expectedVersion", 0,
                "assignedMembershipId", worker.member(), "scheduledAt", start.toString(), "busyUntil", start.plusHours(1).toString()), 200);
        UUID task = UUID.fromString(assigned.path("workTaskId").asText());
        // Fixture represents each current task state; no cancelled-request lifecycle policy is changed.
        jdbc.update("update work_tasks set status=?,progress_percent=?,completed_at=null where farm_id=? and id=?",
                taskStatus, taskStatus.equals("COMPLETED") ? 100 : 0, owner.farm(), task);
        int noticesBefore = notices(worker.user());
        int auditsBefore = jdbc.queryForObject("select count(*) from cattle_audit_logs where farm_id=?", Integer.class, owner.farm());
        Map<String, Object> record = new HashMap<>(Map.of("expectedVersion", 1));
        if (explicitTime) record.put("movedAt", clock.now().minusHours(1).truncatedTo(ChronoUnit.SECONDS).toString());

        send(owner, post("/field-requests/" + id + "/record"), record, 409);

        assertThat(jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, cow)).isEqualTo(a);
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where cattle_id=?", Integer.class, cow)).isZero();
        JsonNode unchanged = send(owner, get("/field-requests/" + id), Map.of(), 200);
        assertThat(unchanged.path("status").asText()).isEqualTo("ASSIGNED");
        assertThat(unchanged.path("version").asLong()).isEqualTo(1);
        assertThat(unchanged.path("recordedMovedAt").isNull()).isTrue();
        assertThat(notices(worker.user())).isEqualTo(noticesBefore);
        assertThat(jdbc.queryForObject("select count(*) from cattle_audit_logs where farm_id=?", Integer.class, owner.farm())).isEqualTo(auditsBefore);
    }

    @Test
    void completedAssignmentAcceptsExplicitMovementTimeAndReplaysWithoutDuplicatingEffects() throws Exception {
        var owner = owner();
        var worker = worker(owner);
        UUID a = barn(owner, "A"), b = barn(owner, "B"), cow = cow(owner, a);
        UUID id = UUID.fromString(send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, b), 201).path("id").asText());
        // Work opens 30 minutes before its time, so the worker can start it now.
        LocalDateTime start = clock.now().plusMinutes(10).truncatedTo(ChronoUnit.MINUTES);
        JsonNode assigned = send(owner, post("/field-requests/" + id + "/assign"), Map.of("expectedVersion", 0,
                "assignedMembershipId", worker.member(), "scheduledAt", start.toString(), "busyUntil", start.plusHours(1).toString()), 200);
        UUID task = UUID.fromString(assigned.path("workTaskId").asText());
        // Fixture: an assignment from before moves were reviewed, done without a hand-in; the owner records the move.
        jdbc.update("delete from work_task_specs where farm_id=? and work_task_id=?", owner.farm(), task);
        send(worker, post("/work-tasks/" + task + "/start"), Map.of("expectedVersion", 0), 200);
        send(worker, post("/work-tasks/" + task + "/complete"), Map.of("expectedVersion", 1, "result", "Moved"), 200);
        LocalDateTime movedAt = clock.now().minusHours(1).truncatedTo(ChronoUnit.SECONDS);
        String key = UUID.randomUUID().toString();
        JsonNode first = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            JsonNode result = json.readTree(mvc.perform(post("/field-requests/" + id + "/record")
                    .header("Authorization", owner.token()).header("X-Farm-Id", owner.farm()).header("Idempotency-Key", key)
                    .contentType("application/json").content(json.writeValueAsString(Map.of("expectedVersion", 1, "movedAt", movedAt.toString()))))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
            assertThat(result.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(result.path("decision").asText()).isEqualTo("ASSIGN_TASK");
            assertThat(LocalDateTime.parse(result.path("recordedMovedAt").asText())).isEqualTo(movedAt);
            if (first == null) first = result;
            else assertThat(result).isEqualTo(first);
        }
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where cattle_id=?", Integer.class, cow)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select moved_at from cattle_movement_records where cattle_id=?", java.sql.Timestamp.class, cow).toLocalDateTime())
                .isEqualTo(movedAt);
        assertThat(notices(worker.user())).isEqualTo(2);
    }

    @Test
    void emergencyConfirmValidationRejectCancelAndSupply() throws Exception {
        var owner = owner();
        var worker = worker(owner);
        var other = worker(owner);
        var foreign = owner();
        UUID a = barn(owner, "A"), iso = barn(owner, "Cách ly"), cow = cow(owner, a);

        LocalDateTime movedAt = clock.now().minusHours(2).truncatedTo(ChronoUnit.MINUTES);
        Map<String, Object> emergency = move("ISOLATION", cow, iso);
        emergency.put("urgency", "URGENT");
        emergency.put("alreadyMovedAt", clock.now().plusHours(1).toString());
        send(worker, post("/field-requests"), emergency, 400);
        emergency.put("alreadyMovedAt", movedAt.toString());
        UUID id = UUID.fromString(send(worker, post("/field-requests"), emergency, 201).path("id").asText());
        send(owner, post("/field-requests/" + id + "/assign"), Map.of("expectedVersion", 0, "assignedMembershipId", worker.member(),
                "scheduledAt", clock.now().plusDays(1).toString(), "busyUntil", clock.now().plusDays(1).plusHours(1).toString()), 409);
        JsonNode confirmed = send(owner, post("/field-requests/" + id + "/record"), Map.of("expectedVersion", 0), 200);
        assertThat(confirmed.path("decision").asText()).isEqualTo("RECORD");
        assertThat(jdbc.queryForObject("select moved_at from cattle_movement_records where cattle_id=?", java.sql.Timestamp.class, cow).toLocalDateTime())
                .isEqualTo(movedAt);

        send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, iso), 409);
        send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, UUID.randomUUID()), 400);
        Map<String, Object> mixed = move("SUPPLY", cow, a);
        mixed.put("supplyName", "Cám");
        send(worker, post("/field-requests"), mixed, 400);

        Map<String, Object> supply = Map.of("type", "SUPPLY", "reason", "Kho còn 12 bao", "urgency", "HIGH",
                "supplyName", "Cám hỗn hợp A", "supplyQuantity", 10, "supplyUnit", "bao");
        UUID sup = UUID.fromString(send(worker, post("/field-requests"), supply, 201).path("id").asText());
        send(owner, post("/field-requests/" + sup + "/record"), Map.of("expectedVersion", 0), 409);
        assertThat(send(owner, post("/field-requests/" + sup + "/order"), Map.of("expectedVersion", 0, "note", "Đã gọi đại lý"), 200)
                .path("status").asText()).isEqualTo("COMPLETED");

        UUID rej = UUID.fromString(send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, a), 201).path("id").asText());
        send(owner, post("/field-requests/" + rej + "/reject"), Map.of("expectedVersion", 0, "reason", " "), 400);
        JsonNode rejected = send(owner, post("/field-requests/" + rej + "/reject"), Map.of("expectedVersion", 0, "reason", "Chuồng A đầy"), 200);
        assertThat(rejected.path("decisionNote").asText()).isEqualTo("Chuồng A đầy");
        send(worker, post("/field-requests/" + rej + "/cancel"), Map.of("expectedVersion", 1), 409);

        UUID mine = UUID.fromString(send(worker, post("/field-requests"), move("CATTLE_MOVE", cow, a), 201).path("id").asText());
        send(other, post("/field-requests/" + mine + "/cancel"), Map.of("expectedVersion", 0), 404);
        assertThat(send(worker, post("/field-requests/" + mine + "/cancel"), Map.of("expectedVersion", 0), 200).path("status").asText()).isEqualTo("CANCELLED");

        send(foreign, get("/field-requests/" + mine), Map.of(), 404);
        mvc.perform(get("/field-requests").header("Authorization", foreign.token()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isForbidden());
        assertThat(send(owner, get("/field-requests?status=PENDING"), Map.of(), 200).at("/page/totalElements").asLong()).isZero();
    }
}
