package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Authenticated HTTP harness over the real shared dispatcher and AgentReadTools, not an MCP endpoint.
 * The inherited fixture replaces external AI ports only; tenant policy, domain reads, SQL and
 * projections remain real. Unknown catalog names must fail as HTTP behavior, not missing classes.
 * Actual Agent message/history routes additionally exercise grounding and persisted-source authority.
 */
@Import(AgentReportingReadIntegrationTest.Endpoints.class)
class AgentReportingReadIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String ENDPOINT = "/test/reporting-tool/read";
    private static final String FCR_FROM = "2026-01-10T12:34:56";
    private static final String FCR_TO = "2026-01-11T12:34:56";
    private static final String WORK_FROM = "2090-01-02T08:00:00";
    private static final String WORK_TO = "2090-01-02T09:00:00";

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired PlatformTransactionManager transactions;

    @Override
    @BeforeEach
    protected void committedFixtures() throws Exception {
        super.committedFixtures();
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, actor.user(), """
                {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT"],
                 "limits":{"activeCattle":50,"workerSeats":10,"aiAgentMonthly":31,"aiVisionMonthly":7}}
                """);
    }

    record ReadInvocation(String name, JsonNode arguments, Boolean list) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {
        @Bean ReportingReadController reportingReadFixtureController(BusinessToolReadDispatcher dispatcher) {
            return new ReportingReadController(dispatcher);
        }
    }

    @RestController
    static class ReportingReadController {
        private final BusinessToolReadDispatcher dispatcher;

        ReportingReadController(BusinessToolReadDispatcher dispatcher) { this.dispatcher = dispatcher; }

        @PostMapping(ENDPOINT)
        Object read(@AuthenticationPrincipal User actor, @RequestHeader("X-Farm-Id") UUID farm,
                    @RequestBody ReadInvocation invocation) {
            Context context = new Context(actor.getId(), farm, "reporting-read-fixture", Set.of("mcp.read"));
            return Boolean.TRUE.equals(invocation.list()) ? dispatcher.list(context)
                    : dispatcher.read(context, invocation.name(), invocation.arguments());
        }
    }

    @Test
    void discoveryAndExecutionAgreeOnOwnerOnlyAndMemberReads() throws Exception {
        Actor worker = worker(actor);
        List<String> owners = toolNames(discover(actor));
        List<String> workers = toolNames(discover(worker));
        assertThat(owners).contains("cattle.history", "growth.report", "fcr.summary", "work.availability");
        assertThat(workers).contains("cattle.history", "fcr.summary")
                .doesNotContain("growth.report", "work.availability");
        read(worker, "growth.report", window("2026-02-01", "2026-03-01"), 403);
        read(worker, "work.availability", window(WORK_FROM, WORK_TO), 403);
    }

    @Test
    void mixedHistoryReturnsFirstTenWithPrivateDetailsRemovedEvenForOwner() throws Exception {
        Actor worker = worker(actor);
        UUID cattle = cattle(actor, null);
        UUID intake = jdbc.queryForObject("SELECT id FROM cattle_intake_records WHERE cattle_id=?",
                UUID.class, cattle);
        UUID movement = movement(actor, cattle);
        List<UUID> weights = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            weights.add(growth(actor, cattle, LocalDate.of(2026, 1, 2).plusDays(i).atTime(8, 0), 201 + i));
        }
        Map<String, Object> input = Map.of("resourceId", cattle.toString());

        JsonNode ownerResult = read(actor, "cattle.history", input, 200);
        JsonNode workerResult = read(worker, "cattle.history", input, 200);
        assertThat(workerResult.path("data")).isEqualTo(ownerResult.path("data"));
        JsonNode page = ownerResult.path("data");
        assertPage(page, 10, 12);
        assertThat(page.at("/items/0/id").asString()).isEqualTo(intake.toString());
        assertThat(page.at("/items/0/type").asString()).isEqualTo("INTAKE");
        assertThat(page.at("/items/0/details/initialWeightKg").decimalValue()).isEqualByComparingTo("200");
        assertThat(page.at("/items/1/id").asString()).isEqualTo(movement.toString());
        assertThat(page.at("/items/1/type").asString()).isEqualTo("MOVEMENT");
        assertThat(page.at("/items/2/id").asString()).isEqualTo(weights.get(0).toString());
        assertThat(page.at("/items/2/type").asString()).isEqualTo("GROWTH");
        assertThat(page.at("/items/9/id").asString()).isEqualTo(weights.get(7).toString());
        assertNoPrivateFields(page, "source", "reason");
        assertThat(ownerResult.toString()).doesNotContain("PRIVATE_SUPPLIER", "PRIVATE_NOTE",
                "PRIVATE_MOVEMENT_REASON", "9876543.21", actor.user().toString());
        assertBounded(ownerResult);
    }

    @Test
    void historyDoesNotRevealForeignOrMissingCattle() throws Exception {
        Actor foreign = owner();
        UUID foreignCattle = cattle(foreign, null);
        Actor worker = worker(actor);
        for (Actor reader : List.of(actor, worker)) {
            JsonNode denied = read(reader, "cattle.history", Map.of("resourceId", foreignCattle.toString()), 404);
            read(reader, "cattle.history", Map.of("resourceId", UUID.randomUUID().toString()), 404);
            assertThat(denied.toString()).doesNotContain(foreignCattle.toString(), "PRIVATE_SUPPLIER");
        }
    }

    @Test
    void historyRequiresCanonicalTargetAndRejectsUnboundedOrUnrelatedArguments() throws Exception {
        UUID cattle = cattle(actor, null);
        read(actor, "cattle.history", Map.of(), 400);
        read(actor, "cattle.history", Map.of("resourceId", "not-a-uuid"), 400);
        read(actor, "cattle.history", Map.of("resourceId", "1-1-1-1-1"), 400);
        for (Map.Entry<String, Object> extra : Map.<String, Object>of(
                "search", "all", "page", 1, "size", 1000, "from", "2026-01-01").entrySet()) {
            Map<String, Object> input = new LinkedHashMap<>(Map.of("resourceId", cattle.toString()));
            input.put(extra.getKey(), extra.getValue());
            read(actor, "cattle.history", input, 400);
        }
    }

    @Test
    void growthUsesHalfOpenDatesAndPreservesSameDayNullAdgWithoutNotes() throws Exception {
        UUID cattle = cattle(actor, null);
        growth(actor, cattle, LocalDateTime.parse("2026-01-31T08:00:00"), 200);
        UUID atFrom = growth(actor, cattle, LocalDateTime.parse("2026-02-01T00:00:00"), 202);
        UUID sameDay = growth(actor, cattle, LocalDateTime.parse("2026-02-01T12:00:00"), 203);
        UUID beforeTo = growth(actor, cattle, LocalDateTime.parse("2026-02-28T23:59:59"), 230);
        UUID atTo = growth(actor, cattle, LocalDateTime.parse("2026-03-01T00:00:00"), 240);

        JsonNode reply = read(actor, "growth.report", window("2026-02-01", "2026-03-01"), 200);
        JsonNode data = reply.path("data");
        assertThat(data.path("from").asString()).isEqualTo("2026-02-01");
        assertThat(data.path("to").asString()).isEqualTo("2026-03-01");
        assertPage(data.path("measurements"), 3, 3);
        assertThat(data.at("/measurements/items/0/id").asString()).isEqualTo(atFrom.toString());
        assertThat(data.at("/measurements/items/0/adgKgPerDay").decimalValue()).isEqualByComparingTo("2");
        assertThat(data.at("/measurements/items/1/id").asString()).isEqualTo(sameDay.toString());
        assertExplicitNull(data.at("/measurements/items/1"), "adgKgPerDay");
        assertThat(data.at("/measurements/items/2/id").asString()).isEqualTo(beforeTo.toString());
        assertThat(data.at("/measurements/items/2/adgKgPerDay").decimalValue()).isEqualByComparingTo("1");
        assertThat(data.toString()).doesNotContain(atTo.toString(), "PRIVATE_NOTE");
        assertNoPrivateFields(data);
        assertBounded(reply);
    }

    @Test
    void growthDetailsAreCappedAtFirstTenWithoutDroppingTotalCount() throws Exception {
        UUID cattle = cattle(actor, null);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(growth(actor, cattle, LocalDate.of(2026, 2, 1).plusDays(i).atTime(8, 0), 210 + i));
        }
        JsonNode reply = read(actor, "growth.report", window("2026-02-01", "2026-03-01"), 200);
        JsonNode measurements = reply.at("/data/measurements");
        assertPage(measurements, 10, 12);
        assertThat(measurements.at("/items/0/id").asString()).isEqualTo(ids.get(0).toString());
        assertThat(measurements.at("/items/9/id").asString()).isEqualTo(ids.get(9).toString());
        assertNoPrivateFields(reply.path("data"));
        assertBounded(reply);
    }

    @Test
    void growthOptionalCattleFilterIsSameFarmAndCannotBeIgnored() throws Exception {
        UUID selected = cattle(actor, null);
        UUID other = cattle(actor, null);
        UUID firstLocal = growth(actor, selected, LocalDateTime.parse("2026-02-01T08:00:00"), 231);
        UUID secondLocal = growth(actor, other, LocalDateTime.parse("2026-02-02T08:00:00"), 999);
        Actor foreign = owner();
        UUID foreignCattle = cattle(foreign, null);
        UUID foreignGrowth = growth(foreign, foreignCattle, LocalDateTime.parse("2026-02-01T08:00:00"), 888);

        Map<String, Object> input = window("2026-02-01", "2026-03-01");
        input.put("resourceId", selected.toString());
        JsonNode filtered = read(actor, "growth.report", input, 200).at("/data/measurements");
        assertPage(filtered, 1, 1);
        assertThat(filtered.at("/items/0/id").asString()).isEqualTo(firstLocal.toString());
        assertThat(filtered.at("/items/0/cattleId").asString()).isEqualTo(selected.toString());
        input.put("resourceId", foreignCattle.toString());
        read(actor, "growth.report", input, 404);
        input.put("resourceId", UUID.randomUUID().toString());
        read(actor, "growth.report", input, 404);
        input.put("resourceId", "not-a-uuid");
        read(actor, "growth.report", input, 400);

        JsonNode reply = read(actor, "growth.report", window("2026-02-01", "2026-03-01"), 200);
        JsonNode result = reply.at("/data/measurements");
        assertPage(result, 2, 2);
        assertThat(result.at("/items/0/id").asString()).isEqualTo(firstLocal.toString());
        assertThat(result.at("/items/0/cattleId").asString()).isEqualTo(selected.toString());
        assertThat(result.at("/items/1/id").asString()).isEqualTo(secondLocal.toString());
        assertThat(result.at("/items/1/cattleId").asString()).isEqualTo(other.toString());
        assertThat(reply.toString()).doesNotContain(foreignCattle.toString(), foreignGrowth.toString());
        assertNoPrivateFields(reply.path("data"));
        assertBounded(reply);
    }

    @Test
    void growthEmptyPeriodIsAnEmptyPageNotFabricatedMeasurements() throws Exception {
        assertPage(read(actor, "growth.report", window("2026-02-01", "2026-02-02"), 200)
                .at("/data/measurements"), 0, 0);
    }

    @Test
    void growthRequiresOneTo366WholeDatesAndRejectsMalformedOrOpenPeriods() throws Exception {
        read(actor, "growth.report", window("2026-02-01", "2026-02-02"), 200);
        read(actor, "growth.report", window("2024-01-01", "2025-01-01"), 200); // leap year: 366
        for (Map<String, Object> input : List.of(
                Map.<String, Object>of(), Map.<String, Object>of("from", "2026-02-01"),
                Map.<String, Object>of("to", "2026-03-01"),
                window("2026-02-01", "2026-02-01"), window("2026-03-01", "2026-02-01"),
                window("2024-01-01", "2025-01-02"), window("2026-02-30", "2026-03-01"),
                window("2026-02-01T00:00:00", "2026-02-02T00:00:00"))) {
            read(actor, "growth.report", input, 400);
        }
    }

    @Test
    void growthRechecksLiveOwnerRoleInsteadOfTrustingIssuedToken() throws Exception {
        Map<String, Object> input = window("2026-02-01", "2026-03-01");
        read(actor, "growth.report", input, 200);
        demoteActorKeepingFarmEligible();
        read(actor, "growth.report", input, 403);
    }

    @Test
    void fcrIsMemberAccessibleAndAggregatesAllCattleWithoutDumpingBoundariesOrFinances() throws Exception {
        Actor worker = worker(actor);
        UUID batch = batch(actor);
        for (int i = 0; i < 12; i++) {
            UUID cattle = cattle(actor, batch);
            growth(actor, cattle, LocalDateTime.parse(FCR_FROM), 200);
            growth(actor, cattle, LocalDateTime.parse(FCR_TO), 220);
        }
        feed(actor, batch, FCR_FROM, "1200");
        feed(actor, batch, FCR_TO, "999999"); // excluded by [from,to), not a calendar-day truncation
        confirmFeed(actor, batch);
        int confirmations = count("feed_completeness_confirmations");
        int audits = count("operations_audit_logs");

        JsonNode ownerResult = read(actor, "fcr.summary", fcrInput(batch), 200);
        JsonNode workerResult = read(worker, "fcr.summary", fcrInput(batch), 200);
        assertThat(workerResult.path("data")).isEqualTo(ownerResult.path("data"));
        JsonNode data = workerResult.path("data");
        assertFcrProjection(data);
        assertThat(data.path("fcr").decimalValue()).isEqualByComparingTo("5");
        assertThat(data.path("totalFeedKg").decimalValue()).isEqualByComparingTo("1200");
        assertThat(data.path("totalGainKg").decimalValue()).isEqualByComparingTo("240");
        assertThat(data.path("reasons").size()).isZero();
        assertThat(count("feed_completeness_confirmations")).isEqualTo(confirmations);
        assertThat(count("operations_audit_logs")).isEqualTo(audits);
        assertThat(counter("used")).isZero();
        assertBounded(workerResult);
    }

    @Test
    void fcrMissingEvidenceStaysNullWithReasonsAndDoesNotAttestFeedCompleteness() throws Exception {
        Actor worker = worker(actor);
        UUID batch = batch(actor);
        JsonNode result = read(worker, "fcr.summary", fcrInput(batch), 200).path("data");
        assertFcrProjection(result);
        for (String field : List.of("fcr", "totalFeedKg", "totalGainKg")) assertExplicitNull(result, field);
        assertThat(textValues(result.path("reasons")))
                .contains("NO_CATTLE", "NO_FEED_DATA", "FEED_NOT_CONFIRMED");
        assertThat(count("feed_completeness_confirmations")).isZero();
        assertThat(count("operations_audit_logs")).isZero();
    }

    @Test
    void fcrMissingEndWeightDoesNotBecomeZeroGainOrAnInventedRatio() throws Exception {
        UUID batch = batch(actor);
        UUID cattle = cattle(actor, batch);
        growth(actor, cattle, LocalDateTime.parse(FCR_FROM), 200);
        feed(actor, batch, FCR_FROM, "50");
        JsonNode data = read(worker(actor), "fcr.summary", fcrInput(batch), 200).path("data");
        assertExplicitNull(data, "fcr");
        assertExplicitNull(data, "totalGainKg");
        assertThat(data.path("totalFeedKg").decimalValue()).isEqualByComparingTo("50");
        assertThat(textValues(data.path("reasons"))).contains("MISSING_BOUNDARY_WEIGHT");
        assertFcrProjection(data);
    }

    @Test
    void fcrUnconvertedFeedDoesNotBecomeZeroFeedOrAnInventedRatio() throws Exception {
        UUID batch = batch(actor);
        UUID cattle = cattle(actor, batch);
        growth(actor, cattle, LocalDateTime.parse(FCR_FROM), 200);
        growth(actor, cattle, LocalDateTime.parse(FCR_TO), 220);
        feed(actor, batch, FCR_FROM, null);
        JsonNode data = read(worker(actor), "fcr.summary", fcrInput(batch), 200).path("data");
        assertExplicitNull(data, "fcr");
        assertExplicitNull(data, "totalFeedKg");
        assertThat(data.path("totalGainKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(textValues(data.path("reasons"))).contains("INCOMPATIBLE_FEED_UNIT");
        assertFcrProjection(data);
    }

    @Test
    void fcrRequiresBatchAndPositiveHistoricalTimestampWindowOfAtMost366Days() throws Exception {
        UUID batch = batch(actor);
        Map<String, Object> input = window("2024-01-01T12:34:56", "2025-01-01T12:34:56");
        input.put("resourceId", batch.toString());
        read(actor, "fcr.summary", input, 200); // exactly 366 days including leap day
        for (Map<String, Object> invalid : List.of(
                window(FCR_FROM, FCR_TO), Map.<String, Object>of("resourceId", batch.toString()),
                fcrWindow(batch, FCR_FROM, FCR_FROM), fcrWindow(batch, FCR_TO, FCR_FROM),
                fcrWindow(batch, "2024-01-01T12:34:56", "2025-01-01T12:34:57"),
                fcrWindow(batch, "2090-01-01T08:00:00", "2090-01-02T08:00:00"),
                fcrWindow(batch, "2026-01-10", "2026-01-11"),
                fcrWindow(batch, "2026-02-30T12:34:56", "2026-03-01T12:34:56"))) {
            read(actor, "fcr.summary", invalid, 400);
        }
        input = fcrInput(batch);
        input.put("resourceId", "not-a-uuid");
        read(actor, "fcr.summary", input, 400);
    }

    @Test
    void fcrForeignAndMissingBatchesRemainNotFoundForSameFarmMembers() throws Exception {
        Actor foreign = owner();
        UUID foreignBatch = batch(foreign);
        for (Actor reader : List.of(actor, worker(actor))) {
            JsonNode denied = read(reader, "fcr.summary", fcrInput(foreignBatch), 404);
            read(reader, "fcr.summary", fcrInput(UUID.randomUUID()), 404);
            assertThat(denied.toString()).doesNotContain(foreignBatch.toString(), "PRIVATE_NOTE");
        }
    }

    @Test
    void availabilityIsAnExactWindowSnapshotAndDoesNotSearchOrReserveLaterTime() throws Exception {
        Actor worker = worker(actor);
        UUID member = membership(worker);
        JsonNode initially = read(actor, "work.availability", window(WORK_FROM, WORK_TO), 200).path("data");
        JsonNode free = memberRow(initially, member);
        assertThat(free.path("state").asString()).isEqualTo("AVAILABLE");
        assertThat(free.path("availabilityVerified").asBoolean()).isTrue();
        assertThat(LocalDateTime.parse(free.path("nextFreeStart").asString()))
                .isEqualTo(LocalDateTime.parse(WORK_FROM));
        assertThat(free.path("busyTotal").asInt()).isZero();
        assertThat(free.path("unknownTotal").asInt()).isZero();

        call(as(post("/work-tasks"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("title", "PRIVATE_NOTE", "scheduledAt", WORK_FROM, "busyUntil", WORK_TO,
                        "dueAt", WORK_TO, "priority", "NORMAL", "assignedMembershipId", member), 201);
        int plans = count("work_time_plans"), slots = count("work_time_slots");
        JsonNode reply = read(actor, "work.availability", window(WORK_FROM, WORK_TO), 200);
        JsonNode conflict = memberRow(reply.path("data"), member);
        assertThat(conflict.path("state").asString()).isEqualTo("CONFLICT");
        assertThat(conflict.path("availabilityVerified").asBoolean()).isTrue();
        assertThat(conflict.path("busyTotal").asInt()).isEqualTo(1);
        assertExplicitNull(conflict, "nextFreeStart"); // searchUntil=to cannot propose a later slot
        assertThat(count("work_time_plans")).isEqualTo(plans);
        assertThat(count("work_time_slots")).isEqualTo(slots);
        assertNoPrivateFields(reply.path("data"));
        assertBounded(reply);
    }

    @Test
    void availabilityPreservesUnverifiedCountsTruncationAndNullNextStart() throws Exception {
        Actor worker = worker(actor);
        UUID member = membership(worker);
        // Legacy tasks really lack time plans; do not mock unknown-source detection.
        for (int i = 0; i < 53; i++) {
            jdbc.update("""
                    INSERT INTO work_tasks(id,farm_id,title,priority,status,scheduled_at,due_at,
                                           assigned_membership_id,created_by)
                    VALUES (?,?,'PRIVATE_NOTE','NORMAL','PLANNED',?::timestamp,?::timestamp,?,?)
                    """, UUID.randomUUID(), actor.farm(), WORK_FROM, WORK_TO, member, actor.user());
        }
        JsonNode reply = read(actor, "work.availability", window(WORK_FROM, WORK_TO), 200);
        JsonNode unverified = memberRow(reply.path("data"), member);
        assertThat(unverified.path("state").asString()).isEqualTo("UNVERIFIED");
        assertThat(unverified.path("availabilityVerified").asBoolean()).isFalse();
        assertThat(unverified.path("unknownTotal").asInt()).isEqualTo(53);
        assertThat(unverified.path("unknownTruncated").asBoolean()).isTrue();
        assertThat(unverified.path("busyTotal").asInt()).isZero();
        assertThat(unverified.path("busyTruncated").asBoolean()).isFalse();
        assertExplicitNull(unverified, "nextFreeStart");
        if (unverified.has("unknownSources")) assertThat(unverified.path("unknownSources").size()).isLessThanOrEqualTo(50);
        assertNoPrivateFields(reply.path("data"));
        assertBounded(reply);
    }

    @Test
    void availabilityCapsMemberPageAndExcludesForeignMembersAndAllNames() throws Exception {
        for (int i = 0; i < 12; i++) worker(actor);
        Actor foreign = owner();
        UUID foreignMembership = membership(foreign);
        JsonNode reply = read(actor, "work.availability", window(WORK_FROM, WORK_TO), 200);
        assertPage(reply.path("data"), 10, 13); // owner plus twelve workers
        assertThat(reply.toString()).doesNotContain(foreignMembership.toString(), "PRIVATE_MEMBER_NAME");
        for (JsonNode item : reply.at("/data/items")) {
            assertThat(item.path("membershipId").asString()).isNotBlank();
            assertThat(item.path("state").asString()).isEqualTo("AVAILABLE");
            assertThat(item.path("availabilityVerified").asBoolean()).isTrue();
        }
        assertNoPrivateFields(reply.path("data"));
        assertBounded(reply);
    }

    @Test
    void availabilityAccepts24HoursButRejectsOpenWideOrAlternateSearchWindows() throws Exception {
        read(actor, "work.availability", window("2090-01-02T08:00:00", "2090-01-03T08:00:00"), 200);
        for (Map<String, Object> invalid : List.of(
                Map.<String, Object>of(), Map.<String, Object>of("from", WORK_FROM),
                window(WORK_FROM, WORK_FROM), window(WORK_TO, WORK_FROM),
                window("2090-01-02T08:00:00", "2090-01-03T08:00:01"),
                window("2090-01-02", "2090-01-03"))) {
            read(actor, "work.availability", invalid, 400);
        }
        for (Map.Entry<String, Object> extra : Map.<String, Object>of(
                "searchUntil", "2090-01-04T08:00:00", "membershipId", membership(actor).toString(),
                "resourceId", UUID.randomUUID().toString(), "search", "replan").entrySet()) {
            Map<String, Object> input = window(WORK_FROM, WORK_TO);
            input.put(extra.getKey(), extra.getValue());
            read(actor, "work.availability", input, 400);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle.history", "growth.report", "fcr.summary", "work.availability"})
    void selectedFarmCannotBeForgedEvenWithAValidOwnerToken(String tool) throws Exception {
        Map<String, Object> input = validInput(tool);
        Actor foreign = owner();
        read(new Actor(actor.user(), foreign.farm(), actor.bearer()), tool, input, 403);
        call(post(ENDPOINT).header("X-Farm-Id", actor.farm()), Map.of("name", tool, "arguments", input), 401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle.history", "growth.report", "fcr.summary", "work.availability"})
    void readsRecheckMembershipAccountAndFarmRevocationOnEveryRequest(String tool) throws Exception {
        Map<String, Object> input = validInput(tool);
        read(actor, tool, input, 200);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        read(actor, tool, input, 403);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        read(actor, tool, input, 200);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", actor.user());
        read(actor, tool, input, 401);
        jdbc.update("UPDATE users SET enabled=true WHERE id=?", actor.user());
        read(actor, tool, input, 200);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", actor.farm());
        read(actor, tool, input, 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle.history", "fcr.summary"})
    void memberReadsStopImmediatelyWhenWorkerMembershipIsRevoked(String tool) throws Exception {
        Actor worker = worker(actor);
        Map<String, Object> input = validInput(tool);
        read(worker, tool, input, 200);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                actor.farm(), worker.user());
        read(worker, tool, input, 403);
        read(actor, tool, input, 200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle.history", "growth.report", "fcr.summary", "work.availability"})
    void closedInputsRejectTenantActorAndOutputLimitOverrides(String tool) throws Exception {
        Map<String, Object> valid = validInput(tool);
        for (Map.Entry<String, Object> extra : Map.<String, Object>of(
                "farmId", UUID.randomUUID().toString(), "actorId", UUID.randomUUID().toString(),
                "size", 1000, "page", 1, "includePrivate", true).entrySet()) {
            Map<String, Object> input = new LinkedHashMap<>(valid);
            input.put(extra.getKey(), extra.getValue());
            read(actor, tool, input, 400);
        }
    }

    @ParameterizedTest
    @CsvSource({"READ,cattle.history", "ADVICE,cattle.history",
            "READ,work.availability", "ADVICE,work.availability"})
    void actualAgentPersistsReportingReadsAndGroundedAdviceWithVisibleSources(ReplyKind kind, String tool) throws Exception {
        UUID cattle = "cattle.history".equals(tool) ? cattle(actor, null) : null;
        if (cattle != null) {
            movement(actor, cattle);
            growth(actor, cattle, LocalDateTime.parse("2026-01-02T08:00:00"), 210);
        }
        String prompt = "Show the recorded reporting snapshot";
        planReporting(kind, tool, cattle, prompt);
        String requestKey = key();

        JsonNode saved = message(requestKey, prompt, 201).path("data");
        assertAgentSnapshot(saved, kind, tool);
        assertPersistedSnapshot(saved);
        assertThat(messages()).isEqualTo(2);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        if (kind == ReplyKind.READ) {
            if (cattle != null) assertPage(saved.path("data"), 3, 3);
            else {
                assertThat(memberRow(saved.path("data"), membership(actor)).path("state").asString()).isEqualTo("AVAILABLE");
                assertThat(saved.path("content").asString()).contains("02/01/2090 08:00", "02/01/2090 09:00");
                assertThat(saved.at("/data/windowFrom").asString()).isEqualTo(WORK_FROM);
                assertThat(saved.at("/data/windowTo").asString()).isEqualTo(WORK_TO);
                assertThat(saved.at("/data/viewerMembershipId").asString()).isEqualTo(membership(actor).toString());
                assertThat(saved.path("answered").asBoolean()).isTrue();
            }
        } else {
            boolean hasRecordedValue = false;
            for (JsonNode fact : saved.at("/data/facts")) {
                JsonNode value = fact.path("value");
                if (cattle != null && value.isNumber() && value.decimalValue().compareTo(new BigDecimal("200")) == 0
                        || cattle == null && "AVAILABLE".equals(value.asString())) hasRecordedValue = true;
            }
            assertThat(hasRecordedValue).as("Advice must ground the recorded weight or availability state").isTrue();
        }

        JsonNode history = agentHistory(200);
        assertThat(history.at("/data/messages").size()).isEqualTo(2);
        assertThat(history.at("/data/messages/0/role").asString()).isEqualTo("USER");
        assertThat(history.at("/data/messages/1")).isEqualTo(saved);
        assertThat(message(requestKey, prompt, 201).path("data")).isEqualTo(saved);
        assertThat(messages()).isEqualTo(2); // replay must not write a second exchange
        assertThat(counter("used")).isEqualTo(1);
    }

    @Test
    void rosterNamesAreOwnerOnlyIncludingHistoryAndReplay() throws Exception {
        UUID member = membership(worker(actor));
        String prompt = "Cho tôi xem danh sách người có thể nhận việc";
        String requestKey = key();
        JsonNode saved = message(requestKey, prompt, 201).path("data");
        assertThat(saved.path("toolName").asString()).isEqualTo("work.assignee.list");
        assertThat(saved.path("answered").asBoolean()).isTrue();
        assertPage(saved.path("data"), 2, 2);
        var employee = memberRow(saved.path("data"), member);
        assertThat(employee.path("displayName").asString()).isEqualTo("PRIVATE_MEMBER_NAME");
        assertThat(employee.propertyNames()).containsExactlyInAnyOrder("membershipId", "displayName");
        assertThat(memberRow(saved.path("data"), membership(actor)).hasNonNull("displayName")).isFalse();
        agentHistory(200);
        demoteActorKeepingFarmEligible();
        message(key(), prompt, 403);
        message(requestKey, prompt, 403);
        agentHistory(403);
        assertThat(messages()).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(value = ReplyKind.class, names = {"READ", "ADVICE"})
    void actualAgentAvailabilityRejectsCurrentWorkerOnNewRequestReplayAndStoredHistory(ReplyKind kind) throws Exception {
        String prompt = "Show the recorded availability snapshot";
        planReporting(kind, "work.availability", null, prompt);
        String requestKey = key();
        JsonNode saved = message(requestKey, prompt, 201).path("data");
        assertAgentSnapshot(saved, kind, "work.availability");
        assertPersistedSnapshot(saved);
        agentHistory(200);

        demoteActorKeepingFarmEligible();
        // Keep the issued token: current role, not the role at planning/save time, owns authorization.
        message(key(), prompt, 403);
        message(requestKey, prompt, 403);
        agentHistory(403);
        assertThat(messages()).isEqualTo(2);
        assertThat(counter("reserved")).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = ReplyKind.class, names = {"READ", "ADVICE"})
    void actualAgentCattleHistoryRemainsRedactedForOwnerSnapshotsAfterDemotion(ReplyKind kind) throws Exception {
        UUID cattle = cattle(actor, null);
        movement(actor, cattle);
        growth(actor, cattle, LocalDateTime.parse("2026-01-02T08:00:00"), 210);
        String prompt = "Show the recorded cattle history";
        planReporting(kind, "cattle.history", cattle, prompt);
        String requestKey = key();
        JsonNode before = message(requestKey, prompt, 201).path("data");
        assertAgentSnapshot(before, kind, "cattle.history");
        assertPersistedSnapshot(before);

        demoteActorKeepingFarmEligible();
        JsonNode replay = message(requestKey, prompt, 201).path("data");
        assertThat(replay).isEqualTo(before);
        assertAgentSnapshot(replay, kind, "cattle.history");
        JsonNode history = agentHistory(200);
        assertThat(history.at("/data/messages/1")).isEqualTo(before);
        assertThat(history.toString()).doesNotContain("PRIVATE_SUPPLIER", "PRIVATE_NOTE", "PRIVATE_MOVEMENT_REASON", "9876543.21");

        JsonNode after = message(key(), prompt, 201).path("data");
        assertAgentSnapshot(after, kind, "cattle.history");
        assertPersistedSnapshot(after);
        assertThat(after.path("sources")).isEqualTo(before.path("sources"));
        assertThat(agentHistory(200).at("/data/messages").size()).isEqualTo(4);
        assertThat(messages()).isEqualTo(4);
        assertThat(counter("used")).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(value = ReplyKind.class, names = {"READ", "ADVICE"})
    void deletedCattleBlocksActualAgentStoredReadAndAdviceHistoryAndReplay(ReplyKind kind) throws Exception {
        UUID cattle = cattle(actor, null);
        movement(actor, cattle);
        growth(actor, cattle, LocalDateTime.parse("2026-01-02T08:00:00"), 210);
        String prompt = "Show the recorded cattle history";
        planReporting(kind, "cattle.history", cattle, prompt);
        String requestKey = key();
        JsonNode saved = message(requestKey, prompt, 201).path("data");
        assertAgentSnapshot(saved, kind, "cattle.history");
        assertPersistedSnapshot(saved);
        agentHistory(200);

        jdbc.update("UPDATE cattle SET deleted_at=now() WHERE farm_id=? AND id=?", actor.farm(), cattle);
        JsonNode deniedReplay = message(requestKey, prompt, 403);
        JsonNode deniedHistory = agentHistory(403);
        assertThat(deniedReplay.path("data").isNull() || deniedReplay.path("data").isMissingNode()).isTrue();
        assertThat(deniedHistory.path("data").isNull() || deniedHistory.path("data").isMissingNode()).isTrue();
        assertThat(messages()).isEqualTo(2);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    @Test
    void unsupportedCatalogNameIsRejectedAtRuntimeWithoutASecondReportingImplementation() throws Exception {
        read(actor, "reporting.unsupported", Map.of(), 400);
        assertThat(counter("used")).isZero();
        assertThat(messages()).isZero();
    }

    private void planReporting(ReplyKind kind, String tool, UUID cattle, String prompt) {
        AgentIntent intent = "cattle.history".equals(tool)
                ? new AgentIntent(kind, tool, cattle.toString(), null, null, null, null, null)
                : new AgentIntent(kind, tool, null, null, WORK_FROM, WORK_TO, null, null);
        // The inherited invocation-aware stub delegates to this external planner port.
        // The inherited generator raises NO_DISPATCH, exercising real grounded fallback rendering.
        when(planner.plan(eq(prompt), anyList())).thenReturn(intent);
    }

    private JsonNode agentHistory(int expected) throws Exception {
        return call(as(get("/agent/conversations/{id}", conversation), actor), null, expected);
    }

    private void assertPersistedSnapshot(JsonNode message) {
        UUID id = UUID.fromString(message.path("id").asString());
        assertThat(jdbc.queryForObject("SELECT reply_kind FROM agent_messages WHERE id=? AND conversation_id=?",
                String.class, id, conversation)).isEqualTo(message.path("kind").asString());
        String data = jdbc.queryForObject("SELECT tool_result::text FROM agent_messages WHERE id=? AND conversation_id=?",
                String.class, id, conversation);
        String sources = jdbc.queryForObject("SELECT source_refs::text FROM agent_messages WHERE id=? AND conversation_id=?",
                String.class, id, conversation);
        assertThat(json.readTree(data)).isEqualTo(message.path("data"));
        assertThat(json.readTree(sources)).isEqualTo(message.path("sources"));
        assertThat(data).doesNotContain("PRIVATE_SUPPLIER", "PRIVATE_NOTE", "PRIVATE_MOVEMENT_REASON", "9876543.21");
    }

    private void assertAgentSnapshot(JsonNode message, ReplyKind kind, String tool) {
        assertThat(message.path("kind").asString()).isEqualTo(kind.name());
        assertThat(message.path("role").asString()).isEqualTo("ASSISTANT");
        assertThat(message.path("sources").isArray()).isTrue();
        assertThat(message.path("sources").size()).isBetween(1, 10);
        Set<JsonNode> sources = new HashSet<>();
        for (JsonNode source : message.path("sources")) {
            assertThat(source.path("resourceType").asString()).isNotBlank();
            UUID.fromString(source.path("resourceId").asString());
            sources.add(source);
        }
        assertThat(sources.size()).isEqualTo(message.path("sources").size());
        if (kind == ReplyKind.READ) {
            assertThat(message.path("toolName").asString()).isEqualTo(tool);
            if ("cattle.history".equals(tool)) assertNoPrivateFields(message.path("data"), "source", "reason");
            else assertNoPrivateFields(message.path("data"));
        } else {
            JsonNode data = message.path("data");
            assertThat(data.path("contextTool").asString()).isEqualTo(tool);
            assertThat(data.path("contextStatus").asString()).isEqualTo("RECORDED");
            assertThat(data.path("generation").asString()).isEqualTo("FALLBACK");
            assertThat(data.path("groundedAt").asString()).isNotBlank();
            assertThat(textValues(data.path("limitations"))).contains("REFERENCE_ONLY", "GENERATION_UNAVAILABLE");
            assertThat(data.path("facts").isArray()).isTrue();
            assertThat(data.path("facts").size()).isBetween(1, 30);
            Set<JsonNode> cited = new HashSet<>();
            for (JsonNode fact : data.path("facts")) cited.add(fact.path("source"));
            assertThat(cited).isEqualTo(sources);
            assertNoPrivateFields(data);
        }
        assertThat(message.toString()).doesNotContain("PRIVATE_SUPPLIER", "PRIVATE_NOTE", "PRIVATE_MOVEMENT_REASON",
                "PRIVATE_MEMBER_NAME", "9876543.21");
        assertBounded(message);
    }

    private JsonNode discover(Actor who) throws Exception {
        return call(as(post(ENDPOINT), who), Map.of("list", true), 200);
    }

    private JsonNode read(Actor who, String tool, Map<String, Object> input, int status) throws Exception {
        return call(as(post(ENDPOINT), who), Map.of("name", tool, "arguments", input), status);
    }

    private Map<String, Object> validInput(String tool) {
        return switch (tool) {
            case "cattle.history" -> new LinkedHashMap<>(Map.of("resourceId", cattle(actor, null).toString()));
            case "growth.report" -> window("2026-02-01", "2026-03-01");
            case "fcr.summary" -> fcrInput(batch(actor));
            case "work.availability" -> window(WORK_FROM, WORK_TO);
            default -> throw new IllegalArgumentException("Unsupported fixture tool");
        };
    }

    private Actor worker(Actor farmOwner) throws Exception {
        Actor account = owner();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status,farm_display_name)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE','PRIVATE_MEMBER_NAME')
                """, UUID.randomUUID(), farmOwner.farm(), account.user());
        return new Actor(account.user(), farmOwner.farm(), account.bearer());
    }

    private void demoteActorKeepingFarmEligible() throws Exception {
        Actor replacement = owner();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                    actor.farm(), actor.user());
            jdbc.update("""
                    INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                    VALUES (?,?,?,'FARM_OWNER','ACTIVE')
                    """, UUID.randomUUID(), actor.farm(), replacement.user());
        });
    }

    private UUID membership(Actor who) {
        return jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, who.farm(), who.user());
    }

    private UUID batch(Actor who) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO production_batches(id,farm_id,name,start_date,status,note)
                VALUES (?,?,?,'2026-01-01','ACTIVE','PRIVATE_NOTE')
                """, id, who.farm(), "Reporting batch " + id);
        return id;
    }

    private UUID cattle(Actor who, UUID batch) {
        UUID id = UUID.randomUUID();
        // Required intake FK is deferred: commit cattle/intake/history together, as existing read tests do.
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status,production_batch_id,note)
                    VALUES (?,?,?,'Brahman','MALE','2024-01-01','ACTIVE',?,'PRIVATE_NOTE')
                    """, id, who.farm(), "reporting-" + id, batch);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'PRIVATE_SUPPLIER','2026-01-01',9876543.21,200,'Recorded normal',?)
                    """, UUID.randomUUID(), who.farm(), id, who.user());
            if (batch != null) {
                jdbc.update("""
                        INSERT INTO cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source)
                        VALUES (?,?,?,?,'2026-01-01T00:00:00','INTAKE')
                        """, UUID.randomUUID(), who.farm(), id, batch);
            }
        });
        return id;
    }

    private UUID growth(Actor who, UUID cattle, LocalDateTime at, int weight) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO growth_records(id,farm_id,cattle_id,measured_at,weight_kg,note,created_by)
                VALUES (?,?,?,?,?,'PRIVATE_NOTE',?)
                """, id, who.farm(), cattle, at, weight, who.user());
        return id;
    }

    private UUID movement(Actor who, UUID cattle) {
        UUID barn = UUID.randomUUID(), id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,20,'ACTIVE')",
                barn, who.farm(), "Reporting barn " + barn);
        jdbc.update("""
                INSERT INTO cattle_movement_records(id,farm_id,cattle_id,to_barn_id,moved_at,reason,created_by)
                VALUES (?,?,?,?,'2026-01-01T06:00:00','PRIVATE_MOVEMENT_REASON',?)
                """, id, who.farm(), cattle, barn, who.user());
        return id;
    }

    private void feed(Actor who, UUID batch, String at, String quantityKg) {
        UUID feedType = UUID.randomUUID();
        String unit = quantityKg == null ? "bag" : "kg";
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status)
                VALUES (?,?,?,?,7654321,'ACTIVE')
                """, feedType, who.farm(), "Reporting feed " + feedType, unit);
        BigDecimal kg = quantityKg == null ? null : new BigDecimal(quantityKg);
        jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,production_batch_id,feed_type_id,fed_at,quantity,
                    unit,unit_price,quantity_kg,cost_amount,note,status,created_by)
                VALUES (?,?,?,?,?::timestamp,?,?,7654321,?,7654321,'PRIVATE_NOTE','ACTIVE',?)
                """, UUID.randomUUID(), who.farm(), batch, feedType, at, kg == null ? BigDecimal.ONE : kg, unit, kg, who.user());
    }

    private void confirmFeed(Actor who, UUID batch) throws Exception {
        call(as(post("/production-batches/" + batch + "/feed-completeness-confirmations"), who)
                        .header("Idempotency-Key", UUID.randomUUID()),
                Map.of("from", FCR_FROM, "to", FCR_TO, "confirmed", true), 201);
    }

    private int count(String table) {
        assertThat(table).isIn("feed_completeness_confirmations", "operations_audit_logs", "work_time_plans", "work_time_slots");
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, actor.farm());
    }

    private static Map<String, Object> window(String from, String to) {
        return new LinkedHashMap<>(Map.of("from", from, "to", to));
    }

    private static Map<String, Object> fcrWindow(UUID batch, String from, String to) {
        Map<String, Object> input = window(from, to);
        input.put("resourceId", batch.toString());
        return input;
    }

    private static Map<String, Object> fcrInput(UUID batch) { return fcrWindow(batch, FCR_FROM, FCR_TO); }

    private static List<String> toolNames(JsonNode definitions) {
        assertThat(definitions.isArray()).isTrue();
        List<String> names = new ArrayList<>();
        for (JsonNode definition : definitions) names.add(definition.path("name").asString());
        return names;
    }

    private static List<String> textValues(JsonNode values) {
        assertThat(values.isArray()).isTrue();
        List<String> result = new ArrayList<>();
        for (JsonNode value : values) result.add(value.asString());
        return result;
    }

    private static JsonNode memberRow(JsonNode page, UUID member) {
        for (JsonNode row : page.path("items")) {
            if (member.toString().equals(row.path("membershipId").asString())) return row;
        }
        throw new AssertionError("Expected same-farm availability member " + member);
    }

    private static void assertPage(JsonNode page, int items, long total) {
        assertThat(page.path("items").isArray()).isTrue();
        assertThat(page.path("items").size()).isEqualTo(items);
        assertThat(page.at("/page/page").asInt()).isZero();
        assertThat(page.at("/page/size").asInt()).isEqualTo(10);
        assertThat(page.at("/page/totalElements").asLong()).isEqualTo(total);
    }

    private static void assertExplicitNull(JsonNode object, String field) {
        assertThat(object.has(field)).as("%s must be present, not replaced by a fabricated zero", field).isTrue();
        assertThat(object.path(field).isNull()).as("%s must preserve domain null", field).isTrue();
    }

    private static void assertFcrProjection(JsonNode data) {
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("fcr", "totalFeedKg", "totalGainKg", "reasons");
        assertThat(data.path("reasons").isArray()).isTrue();
        assertThat(data.path("reasons").size()).isLessThanOrEqualTo(9);
        assertNoPrivateFields(data);
        assertThat(data.toString()).doesNotContain("boundaries", "evidence", "7654321", "PRIVATE_NOTE");
    }

    private static void assertNoPrivateFields(JsonNode node, String... extraPrivateFields) {
        if (node.isObject()) {
            if (extraPrivateFields.length > 0) assertThat(node.propertyNames()).doesNotContain(extraPrivateFields);
            assertThat(node.propertyNames()).doesNotContain("purchasePrice", "createdBy", "actorId",
                    "note", "farmId", "createdAt", "updatedAt", "unitPrice", "referencePrice",
                    "costAmount", "fullName", "displayName", "farmDisplayName", "email", "password");
            for (String name : node.propertyNames()) assertNoPrivateFields(node.path(name), extraPrivateFields);
        } else if (node.isArray()) {
            for (JsonNode item : node) assertNoPrivateFields(item, extraPrivateFields);
        }
    }

    private void assertBounded(JsonNode result) {
        assertThat(result.path("sources").isArray()).isTrue();
        assertThat(result.path("sources").size()).isLessThanOrEqualTo(10);
        assertThat(json.writeValueAsBytes(result.path("data")).length).isLessThanOrEqualTo(65536);
    }
}
