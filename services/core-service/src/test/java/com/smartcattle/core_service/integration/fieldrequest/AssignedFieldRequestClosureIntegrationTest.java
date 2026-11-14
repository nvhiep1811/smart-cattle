package com.smartcattle.core_service.integration.fieldrequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.integration.operations.feeding.LifecycleTestSupport;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AssignedFieldRequestClosureIntegrationTest extends LifecycleTestSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private record Fixture(Actor owner, Actor worker, UUID cow, UUID barn, UUID request, UUID task, JsonNode assigned) { }

    private Fixture assigned() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        UUID from = barn(owner), to = barn(owner), cow = cow(owner, from);
        JsonNode created = write(worker, "/field-requests", Map.of("type", "CATTLE_MOVE", "cattleIds", java.util.List.of(cow),
                "toBarnId", to, "reason", "Move requested", "urgency", "NORMAL"), 201);
        UUID request = UUID.fromString(created.path("id").asText());
        JsonNode assigned = write(owner, "/field-requests/" + request + "/assign", Map.of("expectedVersion", 0,
                "assignedMembershipId", worker.member(), "scheduledAt", "2026-09-11T08:00:00",
                "busyUntil", "2026-09-11T08:30:00"), 200);
        return new Fixture(owner, worker, cow, from, request, UUID.fromString(assigned.path("workTaskId").asText()), assigned);
    }

    private Fixture cancelled() throws Exception {
        Fixture x = assigned();
        write(x.owner(), "/work-tasks/" + x.task() + "/cancel", Map.of("expectedVersion", 0, "reason", "No longer needed"), 200);
        return x;
    }

    private String route(Fixture x) { return "/field-requests/" + x.request() + "/close"; }
    private Map<String, Object> closure(long version) { return Map.of("expectedVersion", version, "reason", "Task cancelled; no move recorded"); }

    private void noMovement(Fixture x) {
        assertThat(jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, x.cow())).isEqualTo(x.barn());
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where cattle_id=?", Integer.class, x.cow())).isZero();
        assertThat(jdbc.queryForObject("select status from work_tasks where id=?", String.class, x.task())).isEqualTo("CANCELLED");
    }

    @Test void ownerClosesCancelledAssignmentWithoutOverwritingAssignmentAuditOrMovingCattle() throws Exception {
        Fixture x = cancelled();
        JsonNode closed = write(x.owner(), route(x), closure(1), 200);
        assertThat(closed.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(closed.path("version").asLong()).isEqualTo(2);
        assertThat(closed.path("decision")).isEqualTo(x.assigned().path("decision"));
        assertThat(closed.path("decidedAt")).isEqualTo(x.assigned().path("decidedAt"));
        assertThat(closed.path("workTaskId").asText()).isEqualTo(x.task().toString());
        assertThat(closed.path("recordedMovedAt").isNull()).isTrue();
        assertThat(closed.path("closeReason").asText()).isEqualTo("Task cancelled; no move recorded");
        assertThat(closed.path("closedBy").asText()).isEqualTo(x.owner().user().toString());
        assertThat(closed.path("closedAt").asText()).isNotBlank();
        assertThat(read(x.owner(), "/field-requests/" + x.request())).isEqualTo(closed);
        noMovement(x);
    }

    @Test void closeReplayDoesNotDuplicateClosureOrRequesterNotification() throws Exception {
        Fixture x = cancelled(); String key = UUID.randomUUID().toString();
        JsonNode first = send(x.owner(), post(route(x)), key, closure(1), 200);
        int notices = jdbc.queryForObject("select count(*) from notification_events where farm_id=? and related_resource_id=?",
                Integer.class, x.owner().farm(), x.request());
        assertThat(send(x.owner(), post(route(x)), key, closure(1), 200)).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from notification_events where farm_id=? and related_resource_id=?",
                Integer.class, x.owner().farm(), x.request())).isEqualTo(notices);
        write(x.owner(), route(x), closure(1), 409);
        send(x.owner(), post(route(x)), key, closure(2), 409);
        noMovement(x);
    }

    @Test void workerAndForeignOwnerCannotCloseAnotherFarmsAssignment() throws Exception {
        Fixture x = cancelled(); Actor foreign = owner();
        write(x.worker(), route(x), closure(1), 403);
        write(foreign, route(x), closure(1), 404);
        assertThat(read(x.owner(), "/field-requests/" + x.request()).path("version").asLong()).isEqualTo(1);
        noMovement(x);
    }

    @Test void replayStillRequiresCurrentOwnerAuthority() throws Exception {
        Fixture x = cancelled(); String key = UUID.randomUUID().toString();
        send(x.owner(), post(route(x)), key, closure(1), 200);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where id=?", x.owner().member());
        send(x.owner(), post(route(x)), key, closure(1), 403);
        noMovement(x);
    }

    @ParameterizedTest @ValueSource(strings = {"PLANNED", "IN_PROGRESS", "COMPLETED"})
    void onlyACancelledLinkedTaskPermitsClosure(String state) throws Exception {
        Fixture x = assigned();
        jdbc.update("update work_tasks set status=?,progress_percent=? where id=?", state, state.equals("COMPLETED") ? 100 : 0, x.task());
        write(x.owner(), route(x), closure(1), 409);
        assertThat(read(x.owner(), "/field-requests/" + x.request()).path("status").asText()).isEqualTo("ASSIGNED");
        assertThat(jdbc.queryForObject("select count(*) from cattle_movement_records where cattle_id=?", Integer.class, x.cow())).isZero();
    }

    @Test void reasonAndCurrentVersionAreRequiredBeforeAnyClosure() throws Exception {
        Fixture x = cancelled();
        write(x.owner(), route(x), closure(0), 409);
        write(x.owner(), route(x), Map.of("reason", "Missing version"), 400);
        write(x.owner(), route(x), Map.of("expectedVersion", 1, "reason", " "), 400);
        write(x.owner(), route(x), Map.of("expectedVersion", 1, "reason", "x".repeat(501)), 400);
        assertThat(read(x.owner(), "/field-requests/" + x.request()).path("version").asLong()).isEqualTo(1);
        noMovement(x);
    }

    @Test void independentlySoldCattleDoesNotRequireFakeMovementToCloseStrandedRequest() throws Exception {
        Fixture x = cancelled();
        jdbc.update("update cattle set status='SOLD' where id=?", x.cow());
        assertThat(write(x.owner(), route(x), closure(1), 200).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select status from cattle where id=?", String.class, x.cow())).isEqualTo("SOLD");
        noMovement(x);
    }

    @Test void twoConcurrentCloseCommandsHaveOneVersionWinner() throws Exception {
        Fixture x = cancelled();
        assertThat(race(() -> responseStatus(x.owner(), route(x), UUID.randomUUID().toString(), closure(1)),
                () -> responseStatus(x.owner(), route(x), UUID.randomUUID().toString(), closure(1))))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(read(x.owner(), "/field-requests/" + x.request()).path("version").asLong()).isEqualTo(2);
        noMovement(x);
    }
}
