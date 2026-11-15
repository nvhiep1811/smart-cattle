package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Test-only HTTP harness for the transport-free dispatcher, NOT an MCP/OAuth endpoint. */
@Import(BusinessToolAuthorizationIntegrationTest.Endpoints.class)
class BusinessToolAuthorizationIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    record Invocation(String name, JsonNode arguments, UUID contextActor, Set<String> scopes, Boolean list) { }
    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {
        @Bean FixtureController businessToolFixtureController(BusinessToolReadDispatcher dispatcher) {
            return new FixtureController(dispatcher);
        }
    }
    @RestController
    static class FixtureController {
        private final BusinessToolReadDispatcher dispatcher;
        FixtureController(BusinessToolReadDispatcher dispatcher) { this.dispatcher = dispatcher; }
        @PostMapping("/test/business-tool/read") Object read(@AuthenticationPrincipal User actor,
                @RequestHeader("X-Farm-Id") UUID farm, @RequestBody Invocation invocation) {
            Context context = new Context(invocation.contextActor() == null ? actor.getId() : invocation.contextActor(),
                    farm, "fixture-client", invocation.scopes() == null ? Set.of("mcp.read") : invocation.scopes());
            return Boolean.TRUE.equals(invocation.list()) ? dispatcher.list(context) : dispatcher.read(context, invocation.name(), invocation.arguments());
        }
    }
    private JsonNode read(Actor who, String tool, Map<String, Object> arguments, int status) throws Exception {
        return call(as(post("/test/business-tool/read"), who), Map.of("name", tool, "arguments", arguments), status);
    }
    private UUID barn(Actor owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status,description) VALUES (?,?,?,30,'ACTIVE','PRIVATE_NOTE')",
                id, owner.farm(), "Barn " + id);
        return id;
    }
    @Test void boundedReadUsesActualRightsAndNeverCallsAnInternalModel() throws Exception {
        for (int i = 0; i < 12; i++) barn(actor);
        var result = read(actor, "barn.list", Map.of(), 200);
        assertThat(result.at("/data/items").size()).isEqualTo(10);
        assertThat(result.at("/data/page/totalElements").asLong()).isEqualTo(12);
        assertThat(result.toString()).doesNotContain("PRIVATE_NOTE");
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void foreignFarmAndForeignResourceAreDeniedWithoutLeakingData() throws Exception {
        Actor other = owner();
        UUID foreignBarn = barn(other);
        read(actor, "barn.get", Map.of("resourceId", foreignBarn.toString()), 404);
        Actor spoofedFarm = new Actor(actor.user(), other.farm(), actor.bearer());
        read(spoofedFarm, "barn.list", Map.of(), 403);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void inventedActorScopeAndUnknownInputAreRejected() throws Exception {
        call(as(post("/test/business-tool/read"), actor), Map.of("name", "barn.list", "arguments", Map.of(),
                "contextActor", UUID.randomUUID()), 403);
        call(as(post("/test/business-tool/read"), actor), Map.of("name", "barn.list", "arguments", Map.of(), "scopes", List.of()), 403);
        read(actor, "barn.list", Map.of("farmId", UUID.randomUUID().toString()), 400);
        read(actor, "finance.summary", Map.of(), 400);
        read(actor, "proposal.execute", Map.of(), 400);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void workerCannotListOwnerReportsOrCallThemAndRevocationStopsReads() throws Exception {
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.farm(), account.user());
        Actor worker = new Actor(account.user(), actor.farm(), account.bearer());
        var definitions = call(as(post("/test/business-tool/read"), worker), Map.of("list", true), 200);
        assertThat(definitions.toString()).doesNotContain("herd.report", "health.report", "feeding.report", "propose_create");
        read(worker, "herd.report", Map.of(), 403);
        read(worker, "herd.report", Map.of("unexpected", "bad"), 403);
        read(worker, "feeding.report", Map.of(), 403);
        read(worker, "feeding.report", Map.of("from", "not-a-date", "to", "2026-01-10"), 403);
        read(worker, "growth.report", Map.of("resourceId", "not-a-uuid"), 403);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), account.user());
        read(worker, "barn.list", Map.of(), 403);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void cattleResultsDoNotExposePurchasePriceOrPrivateNotes() throws Exception {
        var cattle = call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()), Map.of("code", "SCOPE-C001", "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                "source", "PRIVATE_SUPPLIER", "entryDate", "2026-01-01", "purchasePrice", 9000000,
                "initialWeightKg", 200, "initialHealthStatus", "Observed normal", "note", "PRIVATE_NOTE"), 201).path("data");
        var result = read(actor, "cattle.get", Map.of("resourceId", cattle.path("id").asString()), 200);
        assertThat(result.at("/data/code").asString()).isEqualTo("SCOPE-C001");
        assertThat(result.toString()).doesNotContain("purchasePrice", "9000000", "PRIVATE_NOTE", "PRIVATE_SUPPLIER");
        var list = read(actor, "cattle.list", Map.of("search", "SCOPE-C001"), 200);
        assertThat(list.at("/data/items").size()).isEqualTo(1);
        assertThat(list.toString()).doesNotContain("purchasePrice", "PRIVATE_NOTE", "PRIVATE_SUPPLIER");
    }

    @ParameterizedTest @ValueSource(strings = {"work.get", "care.schedule.get", "feeding.schedule.get", "vaccination.schedule.get"})
    void operationalDetailsPreserveAssigneeTenantAndRevocationRules(String tool) throws Exception {
        Actor account = owner(), second = owner(); UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                membership, actor.farm(), account.user());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.farm(), second.user());
        Actor assigned = new Actor(account.user(), actor.farm(), account.bearer());
        Actor unassigned = new Actor(second.user(), actor.farm(), second.bearer());
        UUID id = operationalDetail(tool, membership);
        Map<String, Object> input = Map.of("resourceId", id.toString());
        assertThat(read(actor, tool, input, 200).at("/data/id").asString()).isEqualTo(id.toString());
        var result = read(assigned, tool, input, 200);
        assertThat(result.at("/data/id").asString()).isEqualTo(id.toString());
        assertThat(result.toString()).doesNotContain("password", "createdBy", "tokenVersion", "purchasePrice", "referencePrice");
        read(unassigned, tool, input, 404);
        read(account, tool, input, 404); // Same identity's unrelated original farm is not the selected farm.
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
        read(assigned, tool, input, 403);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    private UUID operationalDetail(String tool, UUID member) throws Exception {
        LocalDateTime at = LocalDateTime.now().plusDays(5).withNano(0);
        String route;
        Map<String, Object> body;
        switch (tool) {
            case "work.get" -> {
                route = "/work-tasks";
                body = Map.of("title", "Read fixture", "scheduledAt", at, "busyUntil", at.plusMinutes(30),
                        "dueAt", at.plusMinutes(45), "priority", "NORMAL", "assignedMembershipId", member);
            }
            case "care.schedule.get" -> {
                route = "/care-schedules";
                body = Map.of("cattleId", readCattle(), "taskContent", "Observe recorded condition", "scheduledAt", at,
                        "priority", "NORMAL", "assignedMembershipId", member, "durationMinutes", 30);
            }
            case "feeding.schedule.get" -> {
                UUID feed = UUID.randomUUID();
                jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,?,'kg',12000,'ACTIVE')",
                        feed, actor.farm(), "Read feed " + feed);
                route = "/feeding-schedules";
                body = Map.of("barnId", barn(actor), "feedTypeId", feed, "plannedQuantity", 10, "scheduledTime", "08:00",
                        "startDate", at.toLocalDate(), "endDate", at.toLocalDate(), "frequency", "ONCE", "assignedMembershipId", member, "durationMinutes", 30);
            }
            case "vaccination.schedule.get" -> {
                UUID cattle = readCattle();
                route = "/vaccination-schedules";
                body = Map.of("targetScope", "CATTLE", "cattleIds", List.of(cattle), "vaccineName", "Recorded plan", "preventedDisease", "Recorded target",
                        "plannedDosage", "Recorded dosage", "scheduledDate", at.toLocalDate(), "scheduledTime", "08:00",
                        "assignedMembershipId", member, "durationMinutes", 30);
            }
            default -> throw new IllegalArgumentException("Unsupported read fixture");
        }
        return UUID.fromString(call(as(post(route), actor).header("Idempotency-Key", UUID.randomUUID()), body, 201).at("/data/id").asString());
    }

    private UUID readCattle() throws Exception {
        return UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "EXT-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE",
                        "birthDate", LocalDate.now().minusYears(2), "entryDate", LocalDate.now().minusDays(1),
                        "source", "Fixture", "purchasePrice", 100, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
    }
}
