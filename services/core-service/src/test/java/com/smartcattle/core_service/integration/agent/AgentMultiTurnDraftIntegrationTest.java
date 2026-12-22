package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.MissingField;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.NoAction;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Propose;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Reason;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.proposals.delegated.creation-enabled=true"})
class AgentMultiTurnDraftIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanupSchema(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @MockitoSpyBean
    OperationsClock operationsClock;

    @Autowired
    ObjectMapper providerJson;

    @Test
    void multiTurnCorrectionAcrossMidnightResolvesGroundedProposalAndReplayIsStable() throws Exception {
        String cow1Code = "MT-1-" + UUID.randomUUID().toString().substring(0, 6);
        String cow2Code = "MT-2-" + UUID.randomUUID().toString().substring(0, 6);
        createCattleWithCode(cow1Code);
        UUID cow2Id = createCattleWithCode(cow2Code);

        Instant preMidnightInstant = Instant.parse("2026-11-14T16:55:00Z"); // 2026-11-14T23:55+07:00
        LocalDateTime preMidnightNow = LocalDateTime.ofInstant(preMidnightInstant, VN_ZONE);
        Instant postMidnightInstant = Instant.parse("2026-11-14T17:02:00Z"); // 2026-11-15T00:02+07:00
        LocalDateTime postMidnightNow = LocalDateTime.ofInstant(postMidnightInstant, VN_ZONE);

        try {
            doReturn(Clock.fixed(preMidnightInstant, VN_ZONE)).when(operationsClock).clock();
            doReturn(preMidnightNow).when(operationsClock).now();

            when(drafts.plan(anyString()))
                    .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));

            JsonNode turn1 = draft(key(), "Vệ sinh chuồng bò " + cow1Code + " ngày mai trong 30 phút", 201);
            assertThat(turn1.at("/data/kind").asString()).isEqualTo("CLARIFICATION");

            Map<String, Object> openRow = jdbc.queryForMap(
                    "SELECT status, version FROM agent_draft_contexts WHERE conversation_id = ?", conversation);
            assertThat(openRow.get("status")).isEqualTo("OPEN");
            assertThat(((Number) openRow.get("version")).longValue()).isEqualTo(1L);

            // Advance OperationsClock past midnight; Turn 1's "ngày mai" must stay anchored to 2026-11-15.
            doReturn(Clock.fixed(postMidnightInstant, VN_ZONE)).when(operationsClock).clock();
            doReturn(postMidnightNow).when(operationsClock).now();

            AtomicReference<AgentDraftPromptContext> capturedPrompt = new AtomicReference<>();
            when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                    .thenAnswer(inv -> {
                        capturedPrompt.set(inv.getArgument(2, AgentDraftPromptContext.class));
                        return new Propose(cow2Code, "Vệ sinh chuồng", "2026-11-15T08:30", "HIGH", 45);
                    });

            String turn2Key = key();
            JsonNode turn2 = draft(turn2Key, "Không, đổi sang " + cow2Code + " lúc 08:30 ưu tiên cao trong 45 phút", 201);
            assertThat(turn2.at("/data/kind").asString()).isEqualTo("PROPOSAL");
            assertThat(turn2.at("/data/proposal/toolName").asString()).isEqualTo("care_schedule.create");
            assertThat(turn2.at("/data/proposal/proposedChanges/cattleId").asString()).isEqualTo(cow2Id.toString());
            assertThat(turn2.at("/data/proposal/proposedChanges/priority").asString()).isEqualTo("HIGH");
            assertThat(turn2.at("/data/proposal/proposedChanges/durationMinutes").asInt()).isEqualTo(45);

            AgentDraftPromptContext promptCtx = capturedPrompt.get();
            assertThat(promptCtx).isNotNull();
            assertThat(promptCtx.priorUserTurns()).singleElement().asString().contains(cow1Code);
            assertThat(promptCtx.resolvedDateHints()).contains("2026-11-15");
            assertThat(promptCtx.entityHints()).noneMatch(h -> h.label().contains("@"));

            Map<String, Object> completedRow = jdbc.queryForMap(
                    "SELECT status, version FROM agent_draft_contexts WHERE conversation_id = ?", conversation);
            // A proposal keeps the context open (flagged proposed) so a later edit can replace it.
            assertThat(completedRow.get("status")).isEqualTo("OPEN");
            assertThat(((Number) completedRow.get("version")).longValue()).isEqualTo(2L);

            // Replay on the exact same Idempotency-Key returns the identical proposal without extra quota use.
            JsonNode replay = draft(turn2Key, "Không, đổi sang " + cow2Code + " lúc 08:30 ưu tiên cao trong 45 phút", 201);
            assertThat(replay.at("/data/proposal/proposalId").asString())
                    .isEqualTo(turn2.at("/data/proposal/proposalId").asString());
            assertThat(counter("used")).isEqualTo(2L);
            assertThat(counter("reserved")).isZero();
        } finally {
            Mockito.reset(operationsClock);
        }
    }

    @Test
    void persistedOpenContextResolvesSinglePronounAndRejectsAmbiguousPronoun() throws Exception {
        String cow1Code = "PR-1-" + UUID.randomUUID().toString().substring(0, 6);
        String cow2Code = "PR-2-" + UUID.randomUUID().toString().substring(0, 6);
        UUID cow1Id = createCattleWithCode(cow1Code);
        createCattleWithCode(cow2Code);

        Instant nowInstant = Instant.parse("2026-11-14T08:00:00Z");
        LocalDateTime anchorNow = LocalDateTime.ofInstant(nowInstant, VN_ZONE);

        try {
            doReturn(Clock.fixed(nowInstant, VN_ZONE)).when(operationsClock).clock();
            doReturn(anchorNow).when(operationsClock).now();

            when(drafts.plan(anyString()))
                    .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
            JsonNode turn1 = draft(key(), "Vệ sinh cho bò " + cow1Code + " ngày mai trong 20 phút", 201);
            assertThat(turn1.at("/data/kind").asString()).isEqualTo("CLARIFICATION");

            when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                    .thenReturn(new Propose(cow1Code, "Vệ sinh cho bò", "2026-11-15T09:00", "NORMAL", 20));
            JsonNode turn2 = draft(key(), "Vệ sinh cho nó lúc 09:00", 201);
            assertThat(turn2.at("/data/kind").asString()).isEqualTo("PROPOSAL");
            assertThat(turn2.at("/data/proposal/proposedChanges/cattleId").asString()).isEqualTo(cow1Id.toString());

            // Fresh conversation: ambiguous pronoun after mentioning two cattle cannot guess cow1Id.
            UUID ambigConv = createConversationFixture();
            when(drafts.plan(anyString()))
                    .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.MULTIPLE));
            call(as(post("/agent/conversations/{id}/action-drafts", ambigConv), actor)
                    .header("Idempotency-Key", key()),
                    Map.of("content", "So sánh " + cow1Code + " và " + cow2Code + " ngày mai trong 20 phút"), 201);

            when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                    .thenReturn(new Propose(cow1Code, "Vệ sinh", "2026-11-15T09:00", "NORMAL", 20));
            JsonNode ambig = call(as(post("/agent/conversations/{id}/action-drafts", ambigConv), actor)
                    .header("Idempotency-Key", key()),
                    Map.of("content", "Vệ sinh cho nó lúc 09:00"), 201);
            assertThat(ambig.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM agent_action_proposals WHERE conversation_id = ?",
                    Integer.class, ambigConv)).isZero();
        } finally {
            Mockito.reset(operationsClock);
        }
    }

    @Test
    void cancellationClosesOpenContextAndBlocksProposalCreation() throws Exception {
        String cowCode = "CN-" + UUID.randomUUID().toString().substring(0, 6);
        createCattleWithCode(cowCode);

        when(drafts.plan(anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
        draft(key(), "Vệ sinh chuồng bò " + cowCode + " ngày mai trong 30 phút", 201);

        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenReturn(new Propose(cowCode, "Vệ sinh chuồng", LocalDate.now(VN_ZONE).plusDays(1) + "T08:00", "NORMAL", 30));
        JsonNode cancelResp = draft(key(), "Thôi đừng tạo nữa", 201);
        assertThat(cancelResp.at("/data/kind").asString()).isEqualTo("UNSUPPORTED");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM agent_draft_contexts WHERE conversation_id = ?",
                String.class, conversation)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action_proposals WHERE conversation_id = ?",
                Integer.class, conversation)).isZero();

        // Cancellation closes open context cleanly even when planner returns NoAction(MISSING_DETAILS).
        UUID cancelNoActionConv = createConversationFixture();
        when(drafts.plan(anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
        call(as(post("/agent/conversations/{id}/action-drafts", cancelNoActionConv), actor)
                .header("Idempotency-Key", key()),
                Map.of("content", "Vệ sinh chuồng bò " + cowCode + " ngày mai trong 30 phút"), 201);

        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
        JsonNode cancelNoActionResp = call(as(post("/agent/conversations/{id}/action-drafts", cancelNoActionConv), actor)
                .header("Idempotency-Key", key()),
                Map.of("content", "Thôi đừng tạo nữa"), 201);
        assertThat(cancelNoActionResp.at("/data/kind").asString()).isEqualTo("UNSUPPORTED");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM agent_draft_contexts WHERE conversation_id = ?",
                String.class, cancelNoActionConv)).isEqualTo("COMPLETED");
    }

    @Test
    void cancellationDoesNotNeedTheModelAndALateReplyCannotReviveTheDraft() throws Exception {
        String code = "STOP-" + UUID.randomUUID().toString().substring(0, 6);
        createCattleWithCode(code);
        when(drafts.plan(anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
        JsonNode first = draft(key(), "Vệ sinh chuồng bò " + code + " ngày mai trong 30 phút", 201);
        assertThat(first.at("/data/kind").asString()).isEqualTo("CLARIFICATION");

        String cancel = "Thôi đừng tạo nữa";
        doThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH))
                .when(drafts).plan(any(AiInvocationContext.class), eq(cancel), any(AgentDraftPromptContext.class));
        String cancelKey = key();
        JsonNode stopped = call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", cancelKey).header("Accept-Language", "vi"),
                Map.of("content", cancel), 201).path("data");
        assertThat(stopped.path("kind").asString()).isEqualTo("UNSUPPORTED");
        assertThat(stopped.path("message").asString()).contains("Đã dừng bản nháp");
        assertThat(call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", cancelKey).header("Accept-Language", "vi"),
                Map.of("content", cancel), 201).path("data")).isEqualTo(stopped);
        JsonNode messages = call(as(get("/agent/conversations/{id}", conversation), actor)
                .header("Accept-Language", "en"), null, 200).at("/data/messages");
        assertThat(messages.size()).isEqualTo(4);
        assertThat(messages.get(1).at("/data/draftOutcome").asString()).isEqualTo("CLARIFICATION");
        assertThat(messages.get(3).path("content").asString()).contains("Đã dừng bản nháp");
        assertThat(messages.get(3).at("/data/draftOutcome").asString()).isEqualTo("CANCELLED");
        verify(drafts, never()).plan(any(AiInvocationContext.class), eq(cancel), any(AgentDraftPromptContext.class));
        verify(drafts, never()).plan(any(AiInvocationContext.class), eq(cancel));
        verify(drafts, never()).plan(cancel);
        assertThat(jdbc.queryForObject("SELECT status FROM agent_draft_contexts WHERE conversation_id=?",
                String.class, conversation)).isEqualTo("COMPLETED");

        when(drafts.plan("Lúc 08:00.")).thenReturn(
                new Propose(code, "Vệ sinh chuồng", LocalDate.now(VN_ZONE).plusDays(1) + "T08:00", "NORMAL", 30));
        JsonNode lateReply = draft(key(), "Lúc 08:00.", 201).path("data");
        assertThat(lateReply.path("kind").asString()).isNotEqualTo("PROPOSAL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?",
                Long.class, conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Long.class, actor.farm())).isZero();
    }

    @Test
    void workerReceivesForbiddenBeforeClarificationAndNeverSeesAssigneeDirectory() throws Exception {
        Worker worker = worker();
        AtomicReference<AgentDraftPromptContext> seenByPlanner = new AtomicReference<>();

        when(drafts.plan(any(AiInvocationContext.class), anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.MULTIPLE));
        call(as(post("/agent/conversations/{id}/action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key()),
                Map.of("content", "Lập kế hoạch bán B001 tuần sau"), 403);

        // Even when planner attempts an Owner-only SELF typed tool with missing/invalid arguments, 403 precedes clarification.
        var badWorkTask = providerJson.readTree("{\"title\":\"Vệ sinh chuồng\"}");
        when(drafts.plan(any(AiInvocationContext.class), anyString()))
                .thenReturn(new ProposeTyped("work_task.create", badWorkTask));
        call(as(post("/agent/conversations/{id}/action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key()),
                Map.of("content", "Vệ sinh chuồng bò ngày mai"), 403);

        // Delegated endpoint also enforces delegated-forbidden tools (cattle_movement.create) with 403 before clarification.
        var badMovement = providerJson.readTree("{\"reason\":\"Chuyển chuồng\"}");
        when(drafts.plan(any(AiInvocationContext.class), anyString()))
                .thenReturn(new ProposeTyped("cattle_movement.create", badMovement));
        call(as(post("/agent/conversations/{id}/delegated-action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key()),
                Map.of("content", "Chuyển chuồng bò ngày mai"), 403);

        // Allowed worker record multi-turn still hides ASSIGNEE directory from prompt context.
        when(drafts.plan(any(AiInvocationContext.class), anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_AT));
        call(as(post("/agent/conversations/{id}/delegated-action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key()),
                Map.of("content", "Ghi nhận chăm sóc kiểm tra móng"), 201);

        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenAnswer(inv -> {
                    seenByPlanner.set(inv.getArgument(2, AgentDraftPromptContext.class));
                    return new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_AT);
                });
        call(as(post("/agent/conversations/{id}/delegated-action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key()),
                Map.of("content", "ngày hôm nay"), 201);
        assertThat(seenByPlanner.get()).isNotNull();
        assertThat(seenByPlanner.get().entityHints()).noneMatch(h -> "ASSIGNEE".equals(h.kind()));
    }

    @Test
    void concurrentTurnsOnSameConversationConflictWithoutCorruptingContext() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> {
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_AT);
        }).when(drafts).plan(anyString());

        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = pool.submit(() -> mvc.perform(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                    .header("Idempotency-Key", key())
                    .contentType("application/json")
                    .content("{\"content\":\"Vệ sinh chuồng bò B001\"}"))
                    .andReturn().getResponse().getStatus());
            Future<Integer> second = pool.submit(() -> mvc.perform(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                    .header("Idempotency-Key", key())
                    .contentType("application/json")
                    .content("{\"content\":\"Vệ sinh chuồng bò B002\"}"))
                    .andReturn().getResponse().getStatus());

            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            List<Integer> statuses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(messages()).isEqualTo(2L);
            assertThat(jdbc.queryForObject(
                    "SELECT version FROM agent_draft_contexts WHERE conversation_id = ?",
                    Long.class, conversation)).isEqualTo(1L);
        }
    }

    @Test
    void midflightCattleDeletionAndQuotaExhaustionFailClosed() throws Exception {
        String cowCode = "DL-" + UUID.randomUUID().toString().substring(0, 6);
        UUID cowId = createCattleWithCode(cowCode);
        String tomorrow = LocalDate.now(VN_ZONE).plusDays(1).toString();

        when(drafts.plan(anyString())).thenAnswer(inv -> {
            jdbc.update("UPDATE cattle SET deleted_at = now() WHERE id = ?", cowId);
            return new Propose(cowCode, "Vệ sinh chuồng", tomorrow + "T08:00", "NORMAL", 30);
        });

        JsonNode afterDelete = draft(key(), "Vệ sinh chuồng bò " + cowCode + " " + tomorrow + " 08:00 trong 30 phút", 201);
        assertThat(afterDelete.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action_proposals WHERE conversation_id = ?",
                Integer.class, conversation)).isZero();

        // Now enforce quota=1 on a fresh farm so quota exhaustion leaves agent_draft_contexts untouched.
        policy(1, true);
        Actor quotaOwner = owner();
        UUID quotaConv = UUID.fromString(call(as(post("/agent/conversations"), quotaOwner), null, 201)
                .at("/data/id").asString());
        when(drafts.plan(anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.SCHEDULED_TIME));
        call(as(post("/agent/conversations/{id}/action-drafts", quotaConv), quotaOwner)
                .header("Idempotency-Key", key()),
                Map.of("content", "Vệ sinh chuồng B001 ngày mai"), 201);
        call(as(post("/agent/conversations/{id}/action-drafts", quotaConv), quotaOwner)
                .header("Idempotency-Key", key()),
                Map.of("content", "lúc 08:00"), 409);
        assertThat(jdbc.queryForObject(
                "SELECT version FROM agent_draft_contexts WHERE conversation_id = ?",
                Long.class, quotaConv)).isEqualTo(1L);
    }

    @Test
    void postMessagesAfterDraftUpdatesFollowUpActionDraftContext() throws Exception {
        String cow1Code = "MS-1-" + UUID.randomUUID().toString().substring(0, 6);
        String cow2Code = "MS-2-" + UUID.randomUUID().toString().substring(0, 6);
        createCattleWithCode(cow1Code);
        UUID cow2Id = createCattleWithCode(cow2Code);
        String tomorrow = LocalDate.now(VN_ZONE).plusDays(1).toString();

        // Turn 1: create initial draft context on cow1 so agent_draft_contexts row exists.
        when(drafts.plan(anyString()))
                .thenReturn(new Propose(cow1Code, "Vệ sinh chuồng", tomorrow + "T08:00", "NORMAL", 20));
        JsonNode turn1 = draft(key(), "Vệ sinh chuồng bò " + cow1Code + " ngày mai lúc 08:00 trong 20 phút", 201);
        assertThat(turn1.at("/data/kind").asString()).isEqualTo("PROPOSAL");

        // Ensure POST /messages lands strictly after agent_draft_contexts.updated_at even on fast local clocks.
        Thread.sleep(20L);
        call(as(post("/agent/conversations/{id}/messages", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("content", "Cho xem thông tin bò " + cow2Code), 201);

        AtomicReference<AgentDraftPromptContext> capturedPrompt = new AtomicReference<>();
        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenAnswer(inv -> {
                    capturedPrompt.set(inv.getArgument(2, AgentDraftPromptContext.class));
                    return new Propose(cow2Code, "Vệ sinh chuồng", tomorrow + "T09:00", "NORMAL", 20);
                });
        JsonNode followUp = draft(key(), "Vệ sinh cho nó ngày mai lúc 09:00 trong 20 phút", 201);
        assertThat(followUp.at("/data/kind").asString()).isEqualTo("PROPOSAL");
        assertThat(followUp.at("/data/proposal/proposedChanges/cattleId").asString()).isEqualTo(cow2Id.toString());
        assertThat(capturedPrompt.get()).isNotNull();
        assertThat(capturedPrompt.get().priorUserTurns()).anyMatch(t -> t.contains(cow2Code));
    }

    @Test
    void multiTurnWorkTaskResolvesAfterPlannedFinishQuickAnswerWithoutLooping() throws Exception {
        Worker assignee = worker();
        UUID membershipId = assignee.membership();
        String tomorrow = LocalDate.now(VN_ZONE).plusDays(1).toString();

        when(drafts.plan(anyString()))
                .thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        JsonNode turn1 = draft(key(),
                "sửa ống nước , thành viên " + membershipId + " , 12:00 bắt đầu hạn " + tomorrow + " 12:30", 201);
        assertThat(turn1.at("/data/kind").asString()).isEqualTo("CLARIFICATION");

        var proposalBody = providerJson.valueToTree(Map.of(
                "title", "sửa ống nước",
                "assignedMembershipId", membershipId.toString(),
                "scheduledAt", tomorrow + "T12:00:00",
                "dueAt", tomorrow + "T12:30:00",
                "busyUntil", tomorrow + "T12:30:00",
                "priority", "NORMAL"));
        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenReturn(new ProposeTyped("work_task.create", proposalBody));
        JsonNode turn2 = draft(key(), "bận đến " + tomorrow + " 12:30", 201);
        assertThat(turn2.at("/data/kind").asString()).isEqualTo("PROPOSAL");
        assertThat(turn2.at("/data/proposal/toolName").asString()).isEqualTo("work_task.create");
        assertThat(turn2.at("/data/proposal/proposedChanges/busyUntil").asString()).isEqualTo(tomorrow + "T12:30:00");
        assertThat(jdbc.queryForObject(
                "SELECT status FROM agent_draft_contexts WHERE conversation_id = ?",
                String.class, conversation)).isEqualTo("OPEN");
    }

    @Test
    void webAssignmentCanBePostponedAndCorrectedWithoutLosingThePendingProposal() throws Exception {
        var id = worker().membership().toString();
        var date = LocalDate.now(VN_ZONE).plusDays(1);
        var day = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var candidate = providerJson.valueToTree(Map.of(
                "title", "dọn máng ăn", "assignedMembershipId", id, "priority", "NORMAL",
                "scheduledAt", date + "T07:00:00", "busyUntil", date + "T07:45:00", "dueAt", date + "T08:00:00"));
        when(drafts.plan(anyString())).thenReturn(new ProposeTyped("work_task.create", candidate));
        var original = draft(key(), "Nhờ thành viên " + id + " dọn máng ăn, bắt đầu " + day
                + " lúc 07:00, dự kiến xong " + day + " lúc 07:45, hạn " + day + " lúc 08:00.", 201);
        assertThat(original.at("/data/kind").asString()).isEqualTo("PROPOSAL");
        var first = UUID.fromString(original.at("/data/proposal/proposalId").asString());
        var editKey = key();
        var instruction = "Cho hạn thêm 15 phút nữa, các thông tin còn lại giữ nguyên nhé";
        var edit = draft(editKey, instruction, 201);
        var changes = edit.at("/data/proposal/proposedChanges");
        assertThat(changes.path("dueAt").asString()).startsWith(date + "T08:15");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(id);
        assertThat(changes.path("scheduledAt").asString()).startsWith(date + "T07:00");
        assertThat(changes.path("busyUntil").asString()).startsWith(date + "T07:45");
        assertThat(changes.path("title").asString()).isEqualTo("dọn máng ăn");
        var second = UUID.fromString(edit.at("/data/proposal/proposalId").asString());
        assertThat(draft(editKey, instruction, 201).at("/data/proposal/proposalId").asString())
                .isEqualTo(second.toString());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, first)).isEqualTo("REJECTED");
        var other = worker().membership();
        var wrongPerson = draft(key(), "Vẫn thành viên " + other + ", chỉ đổi hạn thành 08:30", 201);
        assertThat(wrongPerson.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        var dated = draft(key(), "Vẫn thành viên " + id + ", chỉ đổi hạn hoàn thành thành 08:30 ngày "
                + day + " thôi", 201);
        var updated = dated.at("/data/proposal/proposedChanges");
        assertThat(updated.path("dueAt").asString()).startsWith(date + "T08:30");
        assertThat(updated.path("assignedMembershipId").asString()).isEqualTo(id);
        assertThat(updated.path("scheduledAt").asString()).startsWith(date + "T07:00");
        assertThat(updated.path("busyUntil").asString()).startsWith(date + "T07:45");
        assertThat(updated.path("title").asString()).isEqualTo("dọn máng ăn");
        var third = UUID.fromString(dated.at("/data/proposal/proposalId").asString());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, second)).isEqualTo("REJECTED");
        assertThat(draft(key(), "Hạn 07:15", 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, third)).isEqualTo("PENDING");
        var fixed = draft(key(), "08:45", 201);
        assertThat(fixed.at("/data/proposal/proposedChanges/dueAt").asString()).startsWith(date + "T08:45");
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, third)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm()))
                .isZero();
    }

    @Test
    void spokenFinishAndRepeatedNameStayBoundToTheSameTaskAcrossTurns() throws Exception {
        var member = worker().membership();
        jdbc.update("UPDATE farm_memberships SET farm_display_name=? WHERE farm_id=? AND id=?",
                "Lô Văn A", actor.farm(), member);
        var date = LocalDate.now(VN_ZONE).plusDays(1);
        var day = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var incomplete = new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL);
        var candidate = providerJson.valueToTree(Map.of(
                "title", "dọn máng", "assignedMembershipId", member.toString(), "priority", "NORMAL",
                "scheduledAt", date + "T15:00:00", "busyUntil", date + "T15:30:00", "dueAt", date + "T16:45:00"));
        when(drafts.plan(anyString())).thenReturn(incomplete);
        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenAnswer(inv -> "hạn 16:45".equals(inv.getArgument(1))
                        ? new ProposeTyped("work_task.create", candidate) : incomplete);
        var prompt = "Giao việc dọn máng cho thành viên " + member + " ngày " + day
                + ", bắt đầu lúc 3 giờ chiều, dự kiến xong lúc 3 rưỡi";
        var ask = draft(key(), prompt, 201);
        assertThat(ask.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(ask.at("/data/message").asString()).contains("15:30");
        assertThat(draft(key(), "hạn 16:45", 201).at("/data/kind").asString()).isEqualTo("PROPOSAL");
        var extended = draft(key(), "Cho hạn thêm 15 phút nữa", 201);
        assertThat(extended.at("/data/proposal/proposedChanges/dueAt").asString()).startsWith(date + "T17:00");
        var uncertain = draft(key(), "Vẫn Lô Văn Anh, chỉ đổi hạn thành 17:15", 201);
        assertThat(uncertain.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        var edit = draft(key(), "Vẫn Lô Văn A, chỉ đổi hạn hoàn thành thành 17:15 ngày " + day + " thôi", 201);
        var changes = edit.at("/data/proposal/proposedChanges");
        assertThat(changes.path("dueAt").asString()).startsWith(date + "T17:15");
        assertThat(changes.path("busyUntil").asString()).startsWith(date + "T15:30");
        assertThat(changes.path("scheduledAt").asString()).startsWith(date + "T15:00");
        assertThat(changes.path("title").asString()).isEqualTo("dọn máng");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(member.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm()))
                .isZero();
    }

    @Test
    void deadlineCorrectionsStayOnTheActiveProposalWithoutAnotherProviderCall() throws Exception {
        var id = worker().membership().toString();
        var date = LocalDate.now(VN_ZONE).plusDays(1);
        var day = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var candidate = providerJson.valueToTree(Map.of(
                "title", "dọn máng ăn", "assignedMembershipId", id, "priority", "NORMAL",
                "scheduledAt", date + "T15:00:00", "busyUntil", date + "T15:30:00", "dueAt", date + "T17:15:00"));
        when(drafts.plan(anyString())).thenReturn(new ProposeTyped("work_task.create", candidate));
        var original = draft(key(), "Nhờ thành viên " + id + " dọn máng ăn, bắt đầu " + day
                + " lúc 15:00, dự kiến xong " + day + " lúc 15:30, hạn " + day + " lúc 17:15.", 201);
        var first = UUID.fromString(original.at("/data/proposal/proposalId").asString());
        Mockito.clearInvocations(drafts);
        var early = draft(key(), "Thôi, đổi hạn chót thành 15:15 ngày " + day.substring(0, 5)
                + " nhé, giữ nguyên giờ làm.", 201);
        assertThat(early.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(early.at("/data/message").asString()).contains("15:30");
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, first)).isEqualTo("PENDING");

        var revised = draft(key(), "Khoan, chỉ sửa hạn chót thành 16:45 thôi, giữ nguyên bản nháp vừa tạo nhé.", 201);
        assertThat(revised.at("/data/proposal/proposedChanges/dueAt").asString()).startsWith(date + "T16:45");
        var second = UUID.fromString(revised.at("/data/proposal/proposalId").asString());
        assertThat(draft(key(), "Đổi hạn chót sang 15:15 ngày " + day, 201)
                .at("/data/message").asString()).contains("15:30");
        var replyKey = key();
        var reply = "Vậy cho hạn 16 giờ 30 nhé.";
        var fixed = draft(replyKey, reply, 201);
        var changes = fixed.at("/data/proposal/proposedChanges");
        assertThat(changes.path("dueAt").asString()).startsWith(date + "T16:30");
        assertThat(changes.path("scheduledAt").asString()).startsWith(date + "T15:00");
        assertThat(changes.path("busyUntil").asString()).startsWith(date + "T15:30");
        assertThat(changes.path("title").asString()).isEqualTo("dọn máng ăn");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(id);
        assertThat(draft(replyKey, reply, 201).at("/data/proposal/proposalId"))
                .isEqualTo(fixed.at("/data/proposal/proposalId"));
        Mockito.verifyNoInteractions(drafts);
        for (var replaced : List.of(first, second)) {
            assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                    String.class, replaced)).isEqualTo("REJECTED");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=? AND confirmation_status='PENDING'",
                Long.class, conversation)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm()))
                .isZero();
    }

    @Test
    void deadlineClarificationAndMultiFieldRevisionLeaveOnePendingProposal() throws Exception {
        var first = worker().membership();
        var second = worker().membership();
        var tomorrow = LocalDate.now(VN_ZONE).plusDays(1).toString();
        var incomplete = new NoAction(Reason.MISSING_DETAILS, MissingField.MULTIPLE);
        when(drafts.plan(anyString())).thenReturn(incomplete);
        var initial = providerJson.valueToTree(Map.of(
                "title", "kiểm tra máng", "assignedMembershipId", first.toString(),
                "scheduledAt", tomorrow + "T15:00:00", "busyUntil", tomorrow + "T15:30:00",
                "dueAt", tomorrow + "T15:50:00", "priority", "NORMAL"));
        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenReturn(incomplete, new ProposeTyped("work_task.create", initial), incomplete);
        var ask = draft(key(), "Giao thành viên " + first + " kiểm tra máng từ 15 giờ đến 15 giờ 30 " + tomorrow, 201);
        assertThat(ask.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        var anchors = draft(key(), "hạn 50 phút", 201);
        assertThat(anchors.at("/data/message").asString()).contains("15:50", "16:20");
        var original = draft(key(), "15:50", 201);
        assertThat(original.at("/data/kind").asString()).isEqualTo("PROPOSAL");
        var edit = draft(key(), "Đổi người làm sang thành viên " + second
                + ", bắt đầu 16:00, làm trong 45 phút, hạn 16:10", 201);
        assertThat(edit.at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        var edited = draft(key(), "deadline 17:30", 201);
        assertThat(edited.at("/data/kind").asString()).isEqualTo("PROPOSAL");
        var changes = edited.at("/data/proposal/proposedChanges");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(second.toString());
        assertThat(changes.path("busyUntil").asString()).startsWith(tomorrow + "T16:45");
        assertThat(changes.path("dueAt").asString()).startsWith(tomorrow + "T17:30");
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, UUID.fromString(original.at("/data/proposal/proposalId").asString()))).isEqualTo("REJECTED");
    }

    private UUID createCattleWithCode(String code) throws Exception {
        return UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", code, "breed", "Brahman", "sex", "FEMALE",
                        "source", "Synthetic fixture", "birthDate", LocalDate.now(VN_ZONE).minusYears(2).toString(),
                        "entryDate", LocalDate.now(VN_ZONE).minusDays(7).toString(), "purchasePrice", 9000000,
                        "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
    }
}
