package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true", "app.mcp.enabled=false",
        "app.proposals.delegated.creation-enabled=true"})
class AgentDelegatedDraftIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired ObjectMapper providerJson;
    @MockitoSpyBean DelegatedProposalAuthorizationRepository rights;
    Worker worker;
    UUID target;
    String prompt;
    AgentActionDraftChoice choice;
    AtomicInteger calls;
    @BeforeEach void candidate() throws Exception {
        worker = worker(); target = cattle(); calls = new AtomicInteger();
        LocalDateTime at = LocalDateTime.now().minusHours(1).withSecond(0).withNano(0);
        prompt = "Ghi nhận chăm sóc bò " + target + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        choice = new AgentActionDraftChoice.ProposeTyped("care_record.create", providerJson.readTree(json.writeValueAsString(Map.of(
                "cattleId", target.toString(), "performedAt", at.toString(), "content", "kiểm tra móng", "result", "bình thường"))));
        when(drafts.plan(anyString())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); calls.incrementAndGet(); return choice;
        });
    }
    private JsonNode draft(String route, String key, String content, int status) throws Exception {
        return call(as(post("/agent/conversations/{id}/" + route, worker.conversation()), worker.actor()).header("Idempotency-Key", key),
                Map.of("content", content), status).path("data");
    }
    @Test void draftReplayCallsPlannerOnceAndSettlesOneAdmissionWithoutWritingActual() throws Exception {
        String key = key(); var first = draft("delegated-action-drafts", key, prompt, 201); var replay = draft("delegated-action-drafts", key, prompt, 201);
        assertThat(first.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(replay.at("/proposal/proposalId")).isEqualTo(first.at("/proposal/proposalId"));
        assertThat(first.at("/proposal/approvalMode").asString()).isEqualTo("OWNER");
        assertThat(first.at("/proposal/requesterId").asString()).isEqualTo(worker.actor().user().toString());
        assertThat(first.at("/proposal/reportedActualNotPhysicallyVerified").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, worker.conversation())).isEqualTo(2);
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero(); assertThat(calls).hasValue(1);
    }
    @Test void workerSelfDraftIsRefusedBeforeAnySpendAndDoesNotBlockTheDelegatedRoute() throws Exception {
        // Self drafting is owner-only; the refusal happens before admission, so the key stays free for the delegated route.
        String key = key(); draft("action-drafts", key, prompt, 403);
        assertThat(calls).hasValue(0); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        draft("delegated-action-drafts", key, prompt, 201);
        assertThat(calls).hasValue(1); assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
    }
    @Test void requesterVersionChangeAfterPlannerCannotRefreshTheOriginalSnapshot() throws Exception {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); calls.incrementAndGet();
            jdbc.update("UPDATE farm_memberships SET version=version+1 WHERE id=?", worker.membership()); return choice;
        }).when(drafts).plan(anyString());
        draft("delegated-action-drafts", key(), prompt, 403);
        assertThat(calls).hasValue(1); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
    }
    @Test void boundedContentAndOwnerAsRequesterFailBeforeAnyAdmissionOrPlannerCall() throws Exception {
        draft("delegated-action-drafts", key(), "x".repeat(2001), 400);
        call(as(post("/agent/conversations/{id}/delegated-action-drafts", conversation), actor).header("Idempotency-Key", key()), Map.of("content", prompt), 403);
        assertThat(calls).hasValue(0); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
    }
    @Test void delegatedPlanningUsesWorkerProposalValidationNotSelfOwnerPermission() throws Exception {
        String code = jdbc.queryForObject("SELECT code FROM cattle WHERE id=?", String.class, target);
        LocalDateTime at = LocalDateTime.now().plusDays(5).withSecond(0).withNano(0);
        choice = new AgentActionDraftChoice.Propose(code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30);
        String content = "Vệ sinh chuồng cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " trong 30 phút";
        var response = draft("delegated-action-drafts", key(), content, 201);
        assertThat(response.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(response.at("/proposal/toolName").asString()).isEqualTo("care_schedule.create");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(counter("used")).isEqualTo(1); assertThat(calls).hasValue(1);
    }

    @Test void completionWaitsOnTheFirstUnionFarmBeforeTakingTheUsageTargetLockAndRechecksRequester() throws Exception {
        UUID firstFarm = UUID.fromString("00000000-0000-0000-0000-000000000001");
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", firstFarm, "First authority farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), firstFarm, worker.actor().user());
        String marker = "delegated-draft-lock-" + UUID.randomUUID(); var entering = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            jdbc.queryForObject("SELECT set_config('application_name',?,true)", String.class, marker);
            entering.countDown(); return invocation.callRealMethod();
        }).when(rights).lock(any(RequesterSnapshot.class), isNull());
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try {
                try (var lock = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                    lock.setObject(1, firstFarm); try (var row = lock.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                var attempt = executor.submit(() -> draft("delegated-action-drafts", key(), prompt, 403));
                assertThat(entering.await(10, TimeUnit.SECONDS)).isTrue();
                long until = System.nanoTime() + Duration.ofSeconds(3).toNanos(); boolean waiting = false;
                while (System.nanoTime() < until) {
                    waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE application_name=? AND wait_event_type='Lock')", Boolean.class, marker));
                    if (waiting) break;
                    Thread.sleep(20);
                }
                assertThat(waiting).as("completion is genuinely waiting on the first union farm").isTrue();
                // Would fail NOWAIT if quota completion had already locked its target farm before the wider set.
                try (var targetLock = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE NOWAIT")) {
                    targetLock.setObject(1, actor.farm()); try (var row = targetLock.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                try (var revoke = blocker.prepareStatement("UPDATE farm_memberships SET version=version+1 WHERE id=?")) {
                    revoke.setObject(1, worker.membership()); assertThat(revoke.executeUpdate()).isEqualTo(1);
                }
                blocker.commit(); attempt.get(15, TimeUnit.SECONDS);
            } finally { blocker.rollback(); }
        }
        assertThat(calls).hasValue(1); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
    }

    @Test void changedPayerPolicyAfterPlannerNeverFallsBackOrPersistsResult() throws Exception {
        doAnswer(invocation -> {
            calls.incrementAndGet();
            jdbc.update("INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'PLATFORM',1,?)", actor.farm(), actor.user());
            return choice;
        }).when(drafts).plan(anyString());
        String key = key(); draft("delegated-action-drafts", key, prompt, 409);
        draft("delegated-action-drafts", key, prompt, 409);
        assertThat(calls).hasValue(1); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
    }

    @Test void draftThrottleAppliesToReplayWithoutExtraInferenceOrQuota() throws Exception {
        String key = key(); for (int i = 0; i < 10; i++) draft("delegated-action-drafts", key, prompt, 201);
        draft("delegated-action-drafts", key, prompt, 429);
        assertThat(calls).hasValue(1); assertThat(counter("used")).isEqualTo(1);
    }
}
