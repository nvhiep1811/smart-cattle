package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true", "app.mcp.enabled=false",
        "app.approvals.human.enabled=true", "app.approvals.human.origin=https://core.example.test",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class AgentDelegatedProposalIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private Map<String, Object> arguments(UUID target) {
        return Map.of("cattleId", target, "taskContent", "PRIVATE_REQUEST_INPUT", "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0),
                "priority", "NORMAL", "durationMinutes", 30);
    }
    private JsonNode create(Worker worker, UUID key, Map<String, Object> args, int status) throws Exception {
        return call(as(post("/agent/conversations/{id}/delegated-action-proposals", worker.conversation()), worker.actor()).header("Idempotency-Key", key),
                Map.of("toolName", "care_schedule.create", "arguments", args), status).path("data");
    }
    private UUID seed(Worker worker, UUID target) throws Exception {
        return UUID.fromString(call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("conversationId", worker.conversation(), "toolName", "care_schedule.create", "arguments", arguments(target)), 200).at("/data/proposalId").asString());
    }
    @Test void rawStructuredDecimalsRetainCentsAndCanonicalReplay() throws Exception {
        var worker = worker(); UUID target = cattle(), key = UUID.randomUUID();
        var first = rawSale(worker, target, key, "100000000000000.01", 201);
        assertThat(first.at("/submittedChanges/items/0/expectedPricePerKg").decimalValue())
                .isEqualByComparingTo("100000000000000.01");
        UUID id = UUID.fromString(first.path("proposalId").asString());
        assertThat(jdbc.queryForObject("SELECT (proposed_changes#>>'{items,0,expectedPricePerKg}')::numeric "
                + "FROM agent_action_proposals WHERE id=?", BigDecimal.class, id)).isEqualByComparingTo("100000000000000.01");
        for (String equivalent : new String[]{"100000000000000.0100", "1.0000000000000001e14"})
            assertThat(rawSale(worker, target, key, equivalent, 201).path("proposalId")).isEqualTo(first.path("proposalId"));
        rawSale(worker, target, key, "100000000000000.02", 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @ParameterizedTest @ValueSource(strings = {"100000000000000.001", "1000000000000000.01", "\"100000000000000.01\""})
    void rawStructuredDecimalsCannotHideExcessScaleDigitsOrStrings(String number) throws Exception {
        rawSale(worker(), cattle(), UUID.randomUUID(), number, 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    private JsonNode rawSale(Worker worker, UUID target, UUID key, String priceToken, int status) throws Exception {
        String body = """
                {"toolName":"sale_plan.create","arguments":{"name":"Exact decimal fixture","expectedSaleDate":"%s",
                "items":[{"cattleId":"%s","expectedPricePerKg":%s,"preparationStatus":"PLANNED"}]}}
                """.formatted(LocalDate.now().plusDays(5), target, priceToken);
        var response = mvc.perform(as(post("/agent/conversations/{id}/delegated-action-proposals", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key).contentType("application/json").content(body)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(response.getContentAsString()).path("data");
    }
    @Test void realStructuredEntryCreatesAndReplaysWithoutInferenceOrDomainMutation() throws Exception {
        var worker = worker(); UUID cattle = cattle(), key = UUID.randomUUID(); var args = arguments(cattle);
        var first = create(worker, key, args, 201); var replay = create(worker, key, args, 201);
        assertThat(replay.path("proposalId")).isEqualTo(first.path("proposalId"));
        assertThat(first.path("approvalMode").asString()).isEqualTo("OWNER");
        assertThat(first.path("requesterId").asString()).isEqualTo(worker.actor().user().toString());
        assertThat(first.path("submittedChanges").toString()).doesNotContain("purchasePrice", "9000000");
        var changed = new LinkedHashMap<>(args); changed.put("taskContent", "Another request");
        create(worker, key, changed, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void listsAreStableMetadataOnlyAndWorkerCannotSeeAnotherRequestersProposal() throws Exception {
        var first = worker(); var second = worker(); UUID cattle = cattle(); UUID one = seed(first, cattle), two = seed(second, cattle);
        var mine = call(as(get("/farms/{farm}/delegated-proposals", actor.farm()), first.actor()), null, 200).path("data");
        assertThat(mine.path("items").size()).isEqualTo(1); assertThat(mine.at("/items/0/proposalId").asString()).isEqualTo(one.toString());
        assertThat(mine.at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(mine.toString()).doesNotContain("PRIVATE_REQUEST_INPUT", "9000000", first.conversation().toString());
        var queue = call(as(get("/farms/{farm}/delegated-proposals", actor.farm()).param("status", "PENDING"), actor), null, 200).path("data");
        assertThat(queue.path("items").size()).isEqualTo(2); assertThat(queue.at("/page/totalElements").asInt()).isEqualTo(2);
        assertThat(queue.toString()).doesNotContain("PRIVATE_REQUEST_INPUT", "9000000", second.conversation().toString());
        call(as(get("/farms/{farm}/delegated-proposals/{id}", actor.farm(), two), first.actor()), null, 403);
        var detail = call(as(get("/farms/{farm}/delegated-proposals/{id}", actor.farm(), one), first.actor()), null, 200).path("data");
        assertThat(detail.at("/submittedChanges/taskContent").asString()).isEqualTo("PRIVATE_REQUEST_INPUT");
        assertThat(detail.toString()).doesNotContain(first.conversation().toString(), "tokenVersion", "9000000");
        call(as(post("/farms/{farm}/delegated-proposals/{id}/withdraw", actor.farm(), one), first.actor()), null, 200);
        call(as(post("/farms/{farm}/delegated-proposals/{id}/withdraw", actor.farm(), one), first.actor()), null, 200);
        assertThat(jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, one)).isEqualTo("WITHDRAW");
    }
    @Test void ownerForeignConversationAndForbiddenEnvelopeFieldsNeverCreateDelegation() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        call(as(post("/agent/conversations/{id}/delegated-action-proposals", conversation), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toolName", "care_schedule.create", "arguments", arguments(cattle)), 403);
        call(as(post("/agent/conversations/{id}/delegated-action-proposals", conversation), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toolName", "care_schedule.create", "arguments", arguments(cattle)), 403);
        call(as(post("/agent/conversations/{id}/delegated-action-proposals", worker.conversation()), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toolName", "care_schedule.create", "arguments", arguments(cattle), "approvalMode", "SELF"), 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void selectorsPagingStatusAndWithdrawalPayloadAreClosed() throws Exception {
        var worker = worker(); UUID id = seed(worker, cattle());
        call(as(get("/farms/{farm}/delegated-proposals", actor.farm()).param("size", "51"), worker.actor()), null, 400);
        call(as(get("/farms/{farm}/delegated-proposals", actor.farm()).param("status", "any"), worker.actor()), null, 400);
        call(as(get("/farms/{farm}/delegated-proposals", UUID.randomUUID()), worker.actor()), null, 400);
        call(as(post("/farms/{farm}/delegated-proposals/{id}/withdraw", actor.farm(), id), worker.actor()), Map.of("requesterId", actor.user()), 400);
        assertThat(jdbc.queryForObject("SELECT decision IS NULL FROM business_proposal_delegations WHERE proposal_id=?", Boolean.class, id)).isTrue();
    }

    @Test void queueCountsAndPaginationExcludeRequestsWhoseOriginalRequesterAuthorityWasRevoked() throws Exception {
        var first = worker(); var second = worker(); UUID target = cattle(); UUID valid = seed(first, target); seed(second, target);
        jdbc.update("UPDATE farm_memberships SET version=version+1 WHERE id=?", second.membership());
        var queue = call(as(get("/farms/{farm}/delegated-proposals", actor.farm()).param("size", "1"), actor), null, 200).path("data");
        assertThat(queue.at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(queue.path("items")).hasSize(1); assertThat(queue.at("/items/0/proposalId").asString()).isEqualTo(valid.toString());
    }
    @Test void structuredCreationThrottleAlsoAppliesToCheapReplay() throws Exception {
        var worker = worker(); UUID key = UUID.randomUUID(); var args = arguments(cattle());
        for (int i = 0; i < 20; i++) create(worker, key, args, 201);
        create(worker, key, args, 429);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void metadataReadThrottleIsActorScopedEvenWhenTheClientAddressChanges() throws Exception {
        var worker = worker();
        for (int i = 0; i < 60; i++) call(as(get("/farms/{farm}/delegated-proposals", actor.farm()), worker.actor()), null, 200);
        call(as(get("/farms/{farm}/delegated-proposals", actor.farm()), worker.actor()), null, 429);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void oversizedBodiesAndMoreThanTwentyTargetsAreRejectedBeforeBinding() throws Exception {
        var worker = worker(); UUID target = cattle(); var large = new LinkedHashMap<>(arguments(target)); large.put("taskContent", "x".repeat(9000));
        create(worker, UUID.randomUUID(), large, 413);
        var targets = new ArrayList<UUID>(); targets.add(target); for (int i = 0; i < 20; i++) targets.add(cattle());
        call(as(post("/agent/conversations/{id}/delegated-action-proposals", worker.conversation()), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toolName", "vaccination_schedule.create", "arguments", Map.of("targetScope", "CATTLE", "cattleIds", targets,
                        "vaccineName", "Fixture", "preventedDisease", "Fixture", "plannedDosage", "2 ml", "scheduledDate", LocalDate.now().plusDays(5).toString(), "scheduledTime", "09:00:00", "durationMinutes", 30)), 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        call(as(post("/agent/conversations/{id}/delegated-action-proposals", worker.conversation()), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toolName", "vaccination_schedule.create", "arguments", Map.of("targetScope", "CATTLE", "cattleIds", targets.subList(0, 20),
                        "vaccineName", "Fixture", "preventedDisease", "Fixture", "plannedDosage", "2 ml", "scheduledDate", LocalDate.now().plusDays(5).toString(), "scheduledTime", "09:00:00", "durationMinutes", 30)), 201);
        verifyNoInteractions(planner, drafts, generator);
    }
}
