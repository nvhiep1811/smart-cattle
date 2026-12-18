package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.MissingField;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.NoAction;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Reason;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Exercises real route, evidence, domain and storage; only the provider boundary is stubbed. */
class AgentNaturalInteractionIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final ZoneId FARM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String ASSIGNEE = "Lô Văn A";
    private static final String TITLE = "Dọn máng ăn";

    @Autowired ObjectMapper providerJson;

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Test
    void equivalentHourSpellingsAndPhrasingProduceTheSamePendingProposalFields() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String iso = date.toString();
        String vn = "%02d/%02d/%d".formatted(date.getDayOfMonth(), date.getMonthValue(), date.getYear());
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 5, 45));

        for (String text : List.of(
                "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + iso + " 5:00, hạn " + iso + " 8:00, bận đến " + iso + " 5:45",
                "Nhờ @Lô Văn A dọn máng ăn, bắt đầu " + vn + " lúc 05:00, hạn " + vn + " lúc 08:00, bận đến " + vn + " lúc 05:45")) {
            conversation = createConversationFixture();
            assertWorkProposal(draft(key(), text, 201).path("data"), worker, date, 5, 45);
        }
        assertThat(workCount()).isZero();
    }

    @Test
    void correctingOnlyTheFinishKeepsTheOtherFieldsAndExecutionReplayCreatesOneTask() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String text = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn "
                + date + " 8:00, bận đến " + date + " 6:00";
        when(drafts.plan(anyString())).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        JsonNode clarification = call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                        .header("Idempotency-Key", key()).header(HttpHeaders.ACCEPT_LANGUAGE, "vi"),
                Map.of("content", text), 201).path("data");
        assertThat(clarification.path("kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(clarification.path("message").asString())
                .contains("giờ kết thúc dự kiến").doesNotContain("người nhận", "giờ bắt đầu", "busyUntil");

        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 6, 45));
        String correction = "À, đổi giờ kết thúc sang 6h45";
        String retryKey = key();
        JsonNode answer = draft(retryKey, correction, 201).path("data");
        assertWorkProposal(answer, worker, date, 6, 45);
        String proposalId = answer.at("/proposal/proposalId").asString();
        assertThat(draft(retryKey, correction, 201).at("/data/proposal/proposalId").asString()).isEqualTo(proposalId);
        assertThat(counter("used")).isEqualTo(2L);
        assertThat(workCount()).isZero();

        call(as(post("/agent/action-proposals/{id}/confirm", proposalId), actor), null, 200);
        assertThat(workCount()).isZero();
        JsonNode executed = call(as(post("/agent/action-proposals/{id}/execute", proposalId), actor), null, 200).path("data");
        assertThat(executed.path("executionStatus").asString()).isEqualTo("SUCCEEDED");
        assertThat(executed.at("/executionResult/resourceType").asString()).isEqualTo("WORK_TASK");
        String taskId = executed.at("/executionResult/resourceId").asString();
        assertThat(call(as(post("/agent/action-proposals/{id}/execute", proposalId), actor), null, 200)
                .at("/data/executionResult/resourceId").asString()).isEqualTo(taskId);

        JsonNode actual = call(as(get("/work-tasks/{id}", taskId), actor), null, 200).path("data");
        assertThat(actual.path("title").asString()).isEqualTo(TITLE);
        assertThat(actual.path("assignedMembershipId").asString()).isEqualTo(worker.membership().toString());
        assertThat(time(actual, "scheduledAt")).isEqualTo(date.atTime(5, 0));
        assertThat(time(actual, "dueAt")).isEqualTo(date.atTime(8, 0));
        assertThat(time(actual, "plannedEndsAt")).isEqualTo(date.atTime(6, 45));
        assertThat(workCount()).isEqualTo(1L);
    }

    @Test
    void editingAPendingProposalReplacesItAndAnUnrelatedRequestDoesNot() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 5, 45));
        String first = draft(key(), "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn "
                + date + " 8:00, bận đến " + date + " 5:45", 201).at("/data/proposal/proposalId").asString();

        // A new request (no edit cue) leaves the first proposal pending.
        String second = draft(key(), "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn "
                + date + " 8:00, bận đến " + date + " 5:45 nữa nhé", 201).at("/data/proposal/proposalId").asString();
        assertThat(status(first)).isEqualTo("PENDING");

        when(drafts.plan(anyString())).thenReturn(new ProposeTyped("work_task.create", providerJson.valueToTree(Map.of(
                "title", TITLE, "assignedMembershipId", worker.membership().toString(),
                "scheduledAt", date.atTime(5, 0).toString(), "dueAt", date.atTime(8, 0).toString(),
                "busyUntil", date.atTime(6, 45).toString(), "priority", "NORMAL"))));
        // shortcut: only the planned finish is editable; other fields need the deterministic time grounding extended.
        JsonNode edited = draft(key(), "À, đổi giờ kết thúc sang 6h45", 201).path("data");
        assertThat(edited.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(time(edited.at("/proposal/proposedChanges"), "busyUntil")).isEqualTo(date.atTime(6, 45));
        assertThat(status(edited.at("/proposal/proposalId").asString())).isEqualTo("PENDING");
        assertThat(status(second)).isEqualTo("REJECTED");
        assertThat(status(first)).isEqualTo("PENDING");
        assertThat(workCount()).isZero();
    }

    @Test
    void correctingAnEarlyDeadlineKeepsTheLastValidatedRevisionAndMarksOnlyItsPredecessorsSuperseded() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String vn = "%02d/%02d/%d".formatted(date.getDayOfMonth(), date.getMonthValue(), date.getYear());
        when(drafts.plan(anyString())).thenReturn(new ProposeTyped("work_task.create", providerJson.valueToTree(Map.of(
                "title", TITLE, "assignedMembershipId", worker.membership().toString(),
                "scheduledAt", date.atTime(16, 30).toString(), "dueAt", date.atTime(17, 15).toString(),
                "busyUntil", date.atTime(17, 0).toString(), "priority", "NORMAL"))));
        String open = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 16:30, hạn "
                + date + " 17:15, bận đến " + date + " 17:00";
        String original = draft(key(), open, 201).at("/data/proposal/proposalId").asString();
        String renamed = draft(key(), "Đổi tên việc thành rửa máng uống", 201).at("/data/proposal/proposalId").asString();
        assertThat(draft(key(), "Đổi hạn chót thành 16:00", 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(status(renamed)).isEqualTo("PENDING");
        String prompt = "Vậy hạn chót là 17:30 ngày " + vn + " nhé";
        String retryKey = key();
        var proposal = draft(retryKey, prompt, 201).at("/data/proposal");
        assertThat(proposal.path("confirmationStatus").asString()).isEqualTo("PENDING");
        var changes = proposal.path("proposedChanges");
        assertThat(changes.path("title").asString()).isEqualTo("rửa máng uống");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(worker.membership().toString());
        assertThat(time(changes, "scheduledAt")).isEqualTo(date.atTime(16, 30));
        assertThat(time(changes, "busyUntil")).isEqualTo(date.atTime(17, 0));
        assertThat(time(changes, "dueAt")).isEqualTo(date.atTime(17, 30));
        assertThat(draft(retryKey, prompt, 201).at("/data/proposal/proposalId")).isEqualTo(proposal.path("proposalId"));
        for (String previous : List.of(original, renamed)) {
            var prior = call(as(get("/agent/action-proposals/{id}", previous), actor), null, 200).path("data");
            assertThat(prior.path("confirmationStatus").asString()).isEqualTo("REJECTED");
            assertThat(prior.path("superseded").asBoolean()).isTrue();
        }
        var rejected = call(as(post("/agent/action-proposals/{id}/reject", proposal.path("proposalId").asString()),
                actor), null, 200).path("data");
        assertThat(rejected.path("confirmationStatus").asString()).isEqualTo("REJECTED");
        assertThat(rejected.path("superseded").asBoolean(false)).isFalse();
        var history = call(as(get("/agent/action-proposals?conversationId=" + conversation), actor),
                null, 200).at("/data/items");
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.at("/0/proposal/superseded").asBoolean(false)).isFalse();
        assertThat(history.at("/1/proposal/superseded").asBoolean()).isTrue();
        assertThat(history.at("/2/proposal/superseded").asBoolean()).isTrue();
        assertThat(workCount()).isZero();
    }

    @Test
    void editingAfterTheProposalWasApprovedNeverRejectsAnotherPendingProposal() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String request = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn "
                + date + " 8:00, bận đến " + date + " 5:45";
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 5, 45));
        String older = draft(key(), request, 201).at("/data/proposal/proposalId").asString();
        String approved = draft(key(), request + " nữa nhé", 201).at("/data/proposal/proposalId").asString();
        call(as(post("/agent/action-proposals/{id}/confirm", approved), actor), null, 200);

        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 6, 45));
        draft(key(), "À, đổi giờ kết thúc sang 6h45", 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Long.class, actor.farm())).isEqualTo(2L);
        var independent = draft(key(), request.replace("5:45", "6:45"), 201);
        assertThat(independent.at("/data/proposal/confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(status(approved)).isEqualTo("CONFIRMED_PENDING_EXECUTION");
        assertThat(status(older)).isEqualTo("PENDING");
    }

    private String status(String proposalId) {
        return jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, UUID.fromString(proposalId));
    }

    @Test
    void askingForHerdCountReturnsTypedDataAndLookingUpAssignedWorkDoesNotDraft() throws Exception {
        cattle();
        cattle();
        AgentIntent herd = new AgentIntent(ReplyKind.READ, "herd.report", null, null, null, null, null, null);
        for (String text : List.of("Đàn bò hiện có bao nhiêu con?", "Trại mình đang nuôi mấy con bò vậy?")) {
            when(planner.plan(eq(text), anyList())).thenReturn(herd);
            JsonNode answer = message(key(), text, 201).path("data");
            assertThat(answer.path("kind").asString()).isEqualTo("READ");
            assertThat(answer.path("toolName").asString()).isEqualTo("herd.report");
            assertThat(answer.at("/data/activeCattleCount").isNumber()).isTrue();
            assertThat(answer.at("/data/activeCattleCount").asInt()).isEqualTo(2);
        }

        String lookup = "Đã giao việc gì sáng nay?";
        when(planner.plan(eq(lookup), anyList())).thenReturn(
                new AgentIntent(ReplyKind.READ, "work.list", null, null, null, null, null, null));
        JsonNode answer = message(key(), lookup, 201).path("data");
        assertThat(answer.path("kind").asString()).isEqualTo("READ");
        assertThat(answer.path("toolName").asString()).isEqualTo("work.list");
        assertThat(answer.at("/data/items").isArray()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Long.class, actor.farm())).isZero();
        assertThat(workCount()).isZero();
    }

    @Test
    void aReadAfterDraftingUsesTheSameConversationWithoutCreatingAnotherProposal() throws Exception {
        Worker worker = namedWorker();
        cattle();
        cattle();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String request = "Nhờ thành viên " + worker.membership() + " dọn máng ăn, bắt đầu " + date
                + " 05:00, hạn " + date + " 08:00, bận đến " + date + " 5:45";
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 5, 45));

        JsonNode drafted = draft(key(), request, 201).path("data");
        assertWorkProposal(drafted, worker, date, 5, 45);
        String proposalId = drafted.at("/proposal/proposalId").asString();
        assertThat(proposalId).isNotBlank();

        String lookup = "Đàn bò hiện có bao nhiêu con?";
        when(planner.plan(eq(lookup), anyList())).thenReturn(
                new AgentIntent(ReplyKind.READ, "herd.report", null, null, null, null, null, null));
        JsonNode read = message(key(), lookup, 201).path("data");
        assertThat(read.path("kind").asString()).isEqualTo("READ");
        assertThat(read.path("toolName").asString()).isEqualTo("herd.report");
        assertThat(read.at("/data/activeCattleCount").isIntegralNumber()).isTrue();
        assertThat(read.at("/data/activeCattleCount").asInt()).isEqualTo(2);

        JsonNode history = call(as(get("/agent/conversations/{id}", conversation), actor), null, 200)
                .at("/data/messages");
        assertThat(history.isArray()).isTrue();
        assertThat(history.size()).isEqualTo(4);
        assertThat(history.get(2).path("content").asString()).isEqualTo(lookup);
        assertThat(history.get(3).path("id").asString()).isEqualTo(read.path("id").asString());
        assertThat(jdbc.queryForList("SELECT id FROM agent_action_proposals WHERE farm_id=?",
                UUID.class, actor.farm())).containsExactly(UUID.fromString(proposalId));
        assertThat(workCount()).isZero();
    }

    @Test
    void aShortBarnReplyGroundsAllFeedingFieldsWhenThePlannerResolvesIt() throws Exception {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Chuồng Xanh',10,'ACTIVE')",
                barn, actor.farm());
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,'Cỏ khô','kg',1,0,'ACTIVE')
                """, feed, actor.farm());
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        when(drafts.plan(anyString())).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.FEEDING_TARGET));
        JsonNode clarification = draft(key(),
                "Lập lịch cho ăn 2,5 kg Cỏ khô vào " + date + " 07:30, một lần trong 30 phút.", 201).path("data");
        assertThat(clarification.path("kind").asString()).isEqualTo("CLARIFICATION");

        when(drafts.plan("Chuồng Xanh.")).thenReturn(new ProposeTyped("feeding_schedule.create", providerJson.valueToTree(
                Map.of("barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2.5,
                        "scheduledTime", "07:30", "startDate", date.toString(), "endDate", date.toString(),
                        "frequency", "ONCE", "durationMinutes", 30))));
        JsonNode answer = draft(key(), "Chuồng Xanh.", 201).path("data");
        assertThat(answer.path("kind").asString()).as("draft reply: %s", answer.path("message").asString())
                .isEqualTo("PROPOSAL");
        assertThat(answer.at("/proposal/proposedChanges/barnId").asString()).isEqualTo(barn.toString());
        assertThat(answer.at("/proposal/proposedChanges/plannedQuantity").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?",
                Long.class, actor.farm())).isZero();
    }

    @Test
    void providerFailureDoesNotForgetAnOpenClarification() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String open = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn " + date + " 8:00";
        String failed = "bận đến 06:50";
        String corrected = "bận đến 06:45";
        when(drafts.plan(open)).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        when(drafts.plan(failed)).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        when(drafts.plan(corrected)).thenReturn(workCandidate(worker, date, 6, 45));

        assertThat(draft(key(), open, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        draft(key(), failed, 503);
        assertThat(workCount()).isZero();
        JsonNode answer = draft(key(), corrected, 201).path("data");
        assertWorkProposal(answer, worker, date, 6, 45);

        JsonNode history = call(as(get("/agent/conversations/{id}", conversation), actor), null, 200).at("/data/messages");
        JsonNode failedPrompt = history.get(2);
        assertThat(failedPrompt.path("content").asString()).isEqualTo(failed);
        assertThat(failedPrompt.hasNonNull("data")).isFalse();
        assertThat(workCount()).isZero();
    }

    @Test
    void bareClockIsAWorkFinishOnlyWhenThatFieldWasRequested() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String open = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn " + date + " 8:00";
        String bare = "Lúc 6:45.";
        when(drafts.plan(open)).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        assertThat(draft(key(), open, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 6, 45));
        assertWorkProposal(draft(key(), bare, 201).path("data"), worker, date, 6, 45);
        JsonNode history = call(as(get("/agent/conversations/{id}", conversation), actor), null, 200).at("/data/messages");
        assertThat(history.get(2).path("content").asString()).isEqualTo(bare);

        conversation = createConversationFixture();
        when(drafts.plan(open)).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.MULTIPLE));
        assertThat(draft(key(), open, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 6, 45));
        assertThat(draft(key(), bare, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");

        conversation = createConversationFixture();
        when(drafts.plan(open)).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        assertThat(draft(key(), open, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 9, 0));
        assertThat(draft(key(), "Lúc 9:00.", 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(workCount()).isZero();
    }

    @Test
    void suggestedStopWordClosesOnlyTheOpenDraft() throws Exception {
        Worker worker = namedWorker();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String open = "Giao việc Dọn máng ăn cho @Lô Văn A, bắt đầu " + date + " 5:00, hạn " + date + " 8:00";
        when(drafts.plan(anyString())).thenReturn(new NoAction(Reason.MISSING_DETAILS, MissingField.BUSY_UNTIL));
        assertThat(draft(key(), open, 201).at("/data/kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(draft(key(), "Thôi.", 201).at("/data/kind").asString()).isEqualTo("UNSUPPORTED");
        JsonNode history = call(as(get("/agent/conversations/{id}", conversation), actor), null, 200).at("/data/messages");
        assertThat(history.get(3).at("/data/draftOutcome").asString()).isEqualTo("CANCELLED");

        when(drafts.plan(anyString())).thenReturn(workCandidate(worker, date, 6, 45));
        assertThat(draft(key(), "bận đến 06:45", 201).at("/data/proposal").isObject()).isFalse();
        assertThat(workCount()).isZero();
    }

    private Worker namedWorker() throws Exception {
        Worker worker = worker();
        jdbc.update("UPDATE farm_memberships SET farm_display_name=? WHERE farm_id=? AND id=?",
                ASSIGNEE, actor.farm(), worker.membership());
        return worker;
    }

    private ProposeTyped workCandidate(Worker worker, LocalDate date, int hours, int minutes) {
        return new ProposeTyped("work_task.create", providerJson.valueToTree(Map.of(
                "title", TITLE,
                "assignedMembershipId", worker.membership().toString(),
                "scheduledAt", date.atTime(5, 0).toString(),
                "dueAt", date.atTime(8, 0).toString(),
                "busyUntil", date.atTime(hours, minutes).toString(),
                "priority", "NORMAL")));
    }

    private static void assertWorkProposal(JsonNode answer, Worker worker, LocalDate date, int hour, int minute) {
        assertThat(answer.path("kind").asString()).as("route outcome: %s", answer.path("message")).isEqualTo("PROPOSAL");
        JsonNode proposal = answer.path("proposal");
        assertThat(proposal.path("toolName").asString()).isEqualTo("work_task.create");
        assertThat(proposal.path("confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(proposal.path("executionStatus").asString()).isEqualTo("NOT_EXECUTED");
        JsonNode changes = proposal.path("proposedChanges");
        assertThat(changes.path("title").asString()).isEqualTo(TITLE);
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(worker.membership().toString());
        assertThat(time(changes, "scheduledAt")).isEqualTo(date.atTime(5, 0));
        assertThat(time(changes, "dueAt")).isEqualTo(date.atTime(8, 0));
        assertThat(time(changes, "busyUntil")).isEqualTo(date.atTime(hour, minute));
    }

    private static LocalDateTime time(JsonNode object, String key) {
        return LocalDateTime.parse(object.path(key).asString());
    }

    private long workCount() {
        return jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm());
    }
}
