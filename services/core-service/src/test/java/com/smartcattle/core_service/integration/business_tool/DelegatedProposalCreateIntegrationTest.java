package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.proposals.delegated.creation-enabled=true"})
class DelegatedProposalCreateIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired PlatformTransactionManager transactions;

    @Test void creationAndReplayPersistOnePendingBindingWithoutDomainMutationOrAiUsage() throws Exception {
        Worker worker = worker(); UUID target = cattle(), key = UUID.randomUUID();
        var args = arguments(target, "Inspect cattle");
        JsonNode first = create(worker, key, args, 200).path("data");
        JsonNode replay = create(worker, key, args, 200).path("data");
        assertThat(replay.path("proposalId")).isEqualTo(first.path("proposalId"));
        assertThat(first.path("approvalMode").asString()).isEqualTo("OWNER");
        assertThat(first.path("requesterId").asString()).isEqualTo(worker.actor().user().toString());
        assertThat(first.path("recorderId").isNull()).isTrue();
        assertThat(first.path("confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(first.path("submittedChanges").toString()).doesNotContain("purchasePrice", "9000000", "email", "tokenVersion");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND approval_mode='OWNER'", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events e JOIN agent_action_proposals p ON p.id=e.proposal_id WHERE p.farm_id=? AND e.event_type='CREATE'", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void changedPayloadConflictsAndRevokedSourceCannotReplayOldInput() throws Exception {
        Worker worker = worker(); UUID target = cattle(), key = UUID.randomUUID();
        var args = arguments(target, "Inspect cattle");
        create(worker, key, args, 200);
        create(worker, key, arguments(target, "Different instruction"), 409);
        jdbc.update("UPDATE farm_memberships SET version=version+1,status='DISABLED' WHERE id=?", worker.membership());
        create(worker, key, args, 403);
    }
    @Test void pendingCapTwentyDoesNotConsumeAReplaySlot() throws Exception {
        Worker worker = worker(); UUID target = cattle(), firstKey = UUID.randomUUID();
        var args = arguments(target, "Inspect cattle");
        create(worker, firstKey, args, 200);
        for (int i = 1; i < 20; i++) create(worker, UUID.randomUUID(), args, 200);
        create(worker, UUID.randomUUID(), args, 429);
        create(worker, firstKey, args, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=? AND requester_id=?", Integer.class,
                actor.farm(), worker.actor().user())).isEqualTo(20);
    }
    @Test void farmPendingCapTwoHundredBlocksARequesterWithNoPendingProposals() throws Exception {
        UUID target = cattle();
        String payload = json.writeValueAsString(arguments(target, "Pending fixture"));
        for (int group = 0; group < 10; group++) {
            Worker other = worker();
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.update("""
                        INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,approval_mode)
                        SELECT gen_random_uuid(),?,?,?,'care_schedule.create','CATTLE',?,?::jsonb,'OWNER' FROM generate_series(1,20)
                        """, other.conversation(), actor.farm(), other.actor().user(), target, payload);
                jdbc.update("""
                        INSERT INTO business_proposal_delegations(proposal_id,farm_id,requester_id,requester_membership_id,
                            requester_membership_version,requester_token_version,request_key,request_fingerprint)
                        SELECT id,farm_id,created_by,?,0,0,gen_random_uuid(),repeat('a',64)
                        FROM agent_action_proposals WHERE conversation_id=? AND farm_id=? AND created_by=?
                        """, other.membership(), other.conversation(), actor.farm(), other.actor().user());
            });
        }
        // Existing over-seat memberships may remain after downgrade; business reads/ordinary operations stay permitted.
        Worker requester = worker();
        JsonNode rejected = create(requester, UUID.randomUUID(), arguments(target, "New request"), 429);
        assertThat(rejected.path("message").asString()).contains("Farm pending");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND approval_mode='OWNER'", Integer.class, actor.farm())).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE requester_id=? AND farm_id=?", Integer.class,
                requester.actor().user(), actor.farm())).isZero();
    }
    private Map<String, Object> arguments(UUID target, String content) {
        return Map.of("cattleId", target, "taskContent", content, "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0),
                "priority", "NORMAL", "durationMinutes", 30);
    }
    private JsonNode create(Worker worker, UUID key, Map<String, Object> arguments, int status) throws Exception {
        return call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", key),
                Map.of("conversationId", worker.conversation(), "toolName", "care_schedule.create", "arguments", arguments), status);
    }
}
