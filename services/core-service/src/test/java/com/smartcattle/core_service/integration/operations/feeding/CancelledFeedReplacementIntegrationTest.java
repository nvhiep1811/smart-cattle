package com.smartcattle.core_service.integration.operations.feeding;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CancelledFeedReplacementIntegrationTest extends LifecycleTestSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final String OCCURRENCE = "2026-09-01T08:00:00";
    private static final String FED_AT = "2026-09-01T08:30:00";
    private static final Map<String, Object> PERIOD = Map.of("from", "2026-09-01T00:00:00",
            "to", "2026-09-02T00:00:00", "confirmed", true);
    private record Fixture(Actor owner, Actor worker, UUID batch, UUID feed, UUID schedule, UUID predecessor,
                           JsonNode original, Timestamp cutoff) { }

    private Fixture fixture(boolean voided) throws Exception {
        Actor owner = owner(), worker = worker(owner);
        UUID batch = UUID.fromString(write(owner, "/production-batches", Map.of("name", "Replacement " + UUID.randomUUID(),
                "startDate", "2026-01-01"), 201).path("id").asText());
        var cow = new HashMap<String, Object>(Map.of("code", "R" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        cow.put("productionBatchId", batch);
        String cattle = write(owner, "/cattle", cow, 201).path("id").asText();
        write(owner, "/cattle/" + cattle + "/growth-records", Map.of("measuredAt", "2026-09-01T00:00:00", "weightKg", 200), 201);
        write(owner, "/cattle/" + cattle + "/growth-records", Map.of("measuredAt", "2026-09-02T00:00:00", "weightKg", 220), 201);
        UUID feed = UUID.fromString(write(owner, "/feed-types", Map.of("name", "Hay", "unit", "kg", "referencePrice", 2), 201)
                .path("id").asText());
        var scheduleBody = new HashMap<String, Object>(Map.of("productionBatchId", batch, "feedTypeId", feed,
                "plannedQuantity", 100, "scheduledTime", "08:00:00", "startDate", "2026-09-01", "endDate", "2026-09-11",
                "frequency", "DAILY", "durationMinutes", 30));
        scheduleBody.put("assignedMembershipId", worker.member());
        UUID schedule = UUID.fromString(write(owner, "/feeding-schedules", scheduleBody, 201).path("id").asText());
        JsonNode original = write(worker, "/daily-feed-logs", Map.of("productionBatchId", batch, "feedTypeId", feed,
                "scheduleId", schedule, "occurrenceAt", OCCURRENCE, "actualQuantity", 100, "fedAt", FED_AT), 201);
        UUID predecessor = UUID.fromString(original.path("id").asText());
        change(owner, "/feeding-schedules/" + schedule, Map.of("status", "CANCELLED"), 200);
        if (voided) write(owner, "/daily-feed-logs/" + predecessor + "/void", Map.of("reason", "Wrong quantity"), 200);
        Timestamp cutoff = jdbc.queryForObject("select cancellation_effective_at from feeding_schedules where id=?", Timestamp.class, schedule);
        return new Fixture(owner, worker, batch, feed, schedule, predecessor, original, cutoff);
    }

    private String route(Fixture x) { return "/daily-feed-logs/" + x.predecessor() + "/replace"; }
    private Map<String, Object> replacement() { return Map.of("actualQuantity", 60, "fedAt", FED_AT, "reason", "Correct measured quantity"); }
    private String confirmations(Fixture x) { return "/production-batches/" + x.batch() + "/feed-completeness-confirmations"; }
    private String fcr(Fixture x) { return "/production-batches/" + x.batch() + "/fcr?from=2026-09-01T00:00:00&to=2026-09-02T00:00:00"; }

    private Map<String, String> snapshot(Actor owner) {
        var result = new HashMap<String, String>();
        for (String table : List.of("daily_feed_logs", "feeding_schedules", "work_tasks", "expense_records",
                "batch_feed_revisions", "feed_completeness_confirmations", "operations_audit_logs", "cattle_command_receipts")) {
            result.put(table, jdbc.queryForObject("select coalesce(jsonb_agg(row_to_json(t)::jsonb order by row_to_json(t)::text),'[]'::jsonb)::text from "
                    + table + " t where farm_id=?", String.class, owner.farm()));
        }
        return result;
    }

    @Test void ownerReplacesHistoricalVoidWithoutReopeningScheduleOrCreatingFutureWork() throws Exception {
        Fixture x = fixture(true);
        JsonNode old = read(x.owner(), "/daily-feed-logs/" + x.predecessor());
        var tasks = jdbc.queryForList("select id,scheduled_at,started_at,completed_at from work_tasks where feeding_schedule_id=? order by id", x.schedule());
        JsonNode row = write(x.owner(), route(x), replacement(), 201);
        assertThat(row.path("id").asText()).isNotEqualTo(x.predecessor().toString());
        assertThat(row.path("predecessorId").asText()).isEqualTo(x.predecessor().toString());
        assertThat(row.path("occurrenceAt")).isEqualTo(x.original().path("occurrenceAt"));
        assertThat(row.path("fedAt")).isEqualTo(x.original().path("fedAt"));
        assertThat(row.path("scheduleId").asText()).isEqualTo(x.schedule().toString());
        assertThat(row.path("quantityKg").decimalValue()).isEqualByComparingTo("60");
        assertThat(row.path("costAmount").decimalValue()).isEqualByComparingTo("120");
        assertThat(row.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(row.path("replacementReason").asText()).isEqualTo("Correct measured quantity");
        assertThat(read(x.owner(), "/daily-feed-logs/" + x.predecessor())).isEqualTo(old);
        assertThat(read(x.owner(), "/feeding-schedules/" + x.schedule()).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select cancellation_effective_at from feeding_schedules where id=?", Timestamp.class, x.schedule())).isEqualTo(x.cutoff());
        assertThat(jdbc.queryForList("select id,scheduled_at,started_at,completed_at from work_tasks where feeding_schedule_id=? order by id", x.schedule())).isEqualTo(tasks);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where feeding_schedule_id=? and status in ('PLANNED','IN_PROGRESS')", Integer.class, x.schedule())).isZero();
        assertThat(jdbc.queryForObject("select amount from expense_records where farm_id=? and source_type='FEED' and source_id=? and status='ACTIVE'",
                java.math.BigDecimal.class, x.owner().farm(), UUID.fromString(row.path("id").asText()))).isEqualByComparingTo("120");
        assertThat(jdbc.queryForObject("select status from expense_records where farm_id=? and source_type='FEED' and source_id=?",
                String.class, x.owner().farm(), x.predecessor())).isEqualTo("VOID");
    }

    @Test void replacementInvalidatesConfirmationAndRestoresFcrOnlyAfterFreshAttestation() throws Exception {
        Fixture x = fixture(true);
        JsonNode confirmation = write(x.owner(), confirmations(x), PERIOD, 201);
        assertThat(read(x.owner(), fcr(x)).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(x.owner(), route(x), replacement(), 201);
        assertThat(jdbc.queryForObject("select invalidated_at is not null from feed_completeness_confirmations where id=?",
                Boolean.class, UUID.fromString(confirmation.path("id").asText()))).isTrue();
        JsonNode stale = read(x.owner(), fcr(x));
        assertThat(stale.path("fcr").isNull()).isTrue();
        assertThat(stale.path("reasons").toString()).contains("FEED_NOT_CONFIRMED").doesNotContain("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(x.owner(), confirmations(x), PERIOD, 201);
        JsonNode current = read(x.owner(), fcr(x));
        assertThat(current.path("reasons").size()).isZero();
        assertThat(current.path("fcr").decimalValue()).isEqualByComparingTo("3");
    }

    @Test void replacementReplayDoesNotDuplicateExpenseRevisionOrAuditAndDifferentKeyCannotFork() throws Exception {
        Fixture x = fixture(true); String key = UUID.randomUUID().toString();
        JsonNode first = send(x.owner(), post(route(x)), key, replacement(), 201);
        var after = snapshot(x.owner());
        assertThat(send(x.owner(), post(route(x)), key, replacement(), 201)).isEqualTo(first);
        assertThat(snapshot(x.owner())).isEqualTo(after);
        write(x.owner(), route(x), replacement(), 409);
        send(x.owner(), post(route(x)), key, Map.of("actualQuantity", 61, "fedAt", FED_AT, "reason", "Different payload"), 409);
        assertThat(snapshot(x.owner())).isEqualTo(after);
    }

    @Test void workerCannotUseReplacementOrOrdinaryCreationOnCancelledSchedule() throws Exception {
        Fixture x = fixture(true);
        var before = snapshot(x.owner());
        write(x.worker(), route(x), replacement(), 403);
        write(x.worker(), "/daily-feed-logs", Map.of("productionBatchId", x.batch(), "feedTypeId", x.feed(),
                "scheduleId", x.schedule(), "occurrenceAt", OCCURRENCE, "actualQuantity", 60, "fedAt", FED_AT), 409);
        assertThat(snapshot(x.owner())).isEqualTo(before);
    }

    @Test void foreignOwnerCannotReplaceLogAndReplayRechecksCurrentOwnerRole() throws Exception {
        Fixture x = fixture(true); Actor foreign = owner();
        write(foreign, route(x), replacement(), 404);
        String key = UUID.randomUUID().toString();
        send(x.owner(), post(route(x)), key, replacement(), 201);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where id=?", x.owner().member());
        send(x.owner(), post(route(x)), key, replacement(), 403);
    }

    @Test void activePredecessorAndMissingCutoffAreNotEligibleForReplacement() throws Exception {
        Fixture active = fixture(false);
        write(active.owner(), route(active), replacement(), 409);
        Fixture legacy = fixture(true);
        jdbc.update("update feeding_schedules set cancellation_effective_at=null where id=?", legacy.schedule());
        var before = snapshot(legacy.owner());
        write(legacy.owner(), route(legacy), replacement(), 409);
        assertThat(snapshot(legacy.owner())).isEqualTo(before);
    }

    @ParameterizedTest @ValueSource(strings = {"2026-09-01 07:59:59", "2026-09-01 08:00:00"})
    void occurrenceAtOrAfterCancellationCutoffCannotBeReplaced(String cutoff) throws Exception {
        Fixture x = fixture(true);
        jdbc.update("update feeding_schedules set cancellation_effective_at=? where id=?", Timestamp.valueOf(cutoff), x.schedule());
        var before = snapshot(x.owner());
        write(x.owner(), route(x), replacement(), 409);
        assertThat(snapshot(x.owner())).isEqualTo(before);
    }

    @Test void historicalOccurrenceDoesNotMoveToCurrentSourceClock() throws Exception {
        Fixture x = fixture(true);
        // Current source metadata can differ from the historical approved occurrence after a round split.
        jdbc.update("update feeding_schedules set scheduled_time='10:00:00' where id=?", x.schedule());
        assertThat(write(x.owner(), route(x), replacement(), 201).path("occurrenceAt"))
                .isEqualTo(x.original().path("occurrenceAt"));
    }

    @Test void correctionRetainsHistoricalUnitPriceRatherThanTodaysCatalogPrice() throws Exception {
        Fixture x = fixture(true);
        change(x.owner(), "/feed-types/" + x.feed(), Map.of("referencePrice", 99, "confirmPriceJump", true), 200);
        JsonNode corrected = write(x.owner(), route(x), replacement(), 201);
        assertThat(corrected.path("unitPrice").decimalValue()).isEqualByComparingTo("2");
        assertThat(corrected.path("costAmount").decimalValue()).isEqualByComparingTo("120");
    }

    @Test void replacementCannotTargetAnActiveScheduleOrAnUnscheduledVoid() throws Exception {
        Fixture x = fixture(true);
        // A genuinely active fixture has no cancellation cutoff; preserve the production DB guard.
        jdbc.update("update feeding_schedules set status='IN_PROGRESS',cancellation_effective_at=null where id=?", x.schedule());
        write(x.owner(), route(x), replacement(), 409);
        UUID direct = UUID.fromString(write(x.owner(), "/daily-feed-logs", Map.of("productionBatchId", x.batch(),
                "feedTypeId", x.feed(), "actualQuantity", 10, "fedAt", FED_AT), 201).path("id").asText());
        write(x.owner(), "/daily-feed-logs/" + direct + "/void", Map.of("reason", "Direct log was wrong"), 200);
        write(x.owner(), "/daily-feed-logs/" + direct + "/replace", replacement(), 409);
    }

    @Test void invalidReplacementPayloadDoesNotWriteAnything() throws Exception {
        Fixture x = fixture(true); var before = snapshot(x.owner());
        write(x.owner(), route(x), Map.of("actualQuantity", 0, "fedAt", FED_AT, "reason", "Invalid"), 400);
        write(x.owner(), route(x), Map.of("actualQuantity", 60, "fedAt", FED_AT, "reason", " "), 400);
        write(x.owner(), route(x), Map.of("actualQuantity", 60, "fedAt", "2026-09-01T07:00:00", "reason", "Too early"), 400);
        write(x.owner(), route(x), Map.of("actualQuantity", 60, "fedAt", "2026-09-12T08:30:00", "reason", "Future actual"), 400);
        assertThat(snapshot(x.owner())).isEqualTo(before);
    }

    @Test void concurrentReplacementsCannotCreateTwoSuccessors() throws Exception {
        Fixture x = fixture(true);
        assertThat(race(() -> responseStatus(x.owner(), route(x), UUID.randomUUID().toString(), replacement()),
                () -> responseStatus(x.owner(), route(x), UUID.randomUUID().toString(), replacement())))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=? and schedule_id=? and status='ACTIVE'",
                Integer.class, x.owner().farm(), x.schedule())).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings = {"expense_records", "feed_completeness_confirmations"})
    void expenseOrConfirmationFailureRollsBackWholeReplacement(String table) throws Exception {
        Fixture x = fixture(true);
        write(x.owner(), confirmations(x), PERIOD, 201);
        var before = snapshot(x.owner()); String key = UUID.randomUUID().toString();
        String constraint = "l03_failure_" + UUID.randomUUID().toString().replace("-", "");
        String predicate = table.equals("expense_records") ? "source_type is distinct from 'FEED' or status<>'ACTIVE'" : "invalidated_at is null";
        // Isolated test schema only; failure applies to this fixture farm, never other test farms.
        String schema = schemaName();
        jdbc.execute("alter table " + schema + "." + table + " add constraint " + constraint
                + " check (farm_id <> '" + x.owner().farm() + "'::uuid or (" + predicate + ")) not valid");
        try {
            send(x.owner(), post(route(x)), key, replacement(), 409);
        } finally {
            jdbc.execute("alter table " + schema + "." + table + " drop constraint " + constraint);
        }
        assertThat(snapshot(x.owner())).isEqualTo(before);
        send(x.owner(), post(route(x)), key, replacement(), 201);
    }
}
