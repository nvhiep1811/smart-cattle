package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Propose;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext.EntityHint;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentDraftContextPolicyTest {
    @Test
    void onlyAnExplicitFieldEditCountsAsAProposalRevision() {
        assertThat(AgentDraftContext.hasRevisionCue("Không, tạo thêm việc khác cho bò B lúc 8:00")).isFalse();
        assertThat(AgentDraftContext.hasRevisionCue("À, đổi giờ kết thúc sang 6h45")).isTrue();
    }

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant FIXED_INSTANT = Instant.parse("2026-11-14T10:00:00Z"); // 2026-11-14T17:00+07:00
    private static final LocalDateTime ANCHOR_NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZONE);

    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(new OperationsClock(Clock.fixed(FIXED_INSTANT, ZONE)));
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void multiTurnCorrectionAndRelativeDateAnchorAcrossMidnightResolveCleanly() {
        UUID farmId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID b001Id = UUID.randomUUID();
        UUID b002Id = UUID.randomUUID();

        // Turn 1 anchored before midnight on 2026-11-14 23:55 -> "ngày mai" = 2026-11-15.
        LocalDateTime preMidnight = LocalDateTime.of(2026, 11, 14, 23, 55);
        // Turn 2 anchored after midnight on 2026-11-15 00:02.
        LocalDateTime postMidnight = LocalDateTime.of(2026, 11, 15, 0, 2);

        AgentDraftContext ctx = new AgentDraftContext(
                farmId, actorId, convId, true, false,
                postMidnight, ZONE, 1L, 2, "OPEN",
                List.of(
                        new AgentDraftContext.TurnEntry("Vệ sinh chuồng bò B001 ngày mai trong 30 phút", preMidnight, ZONE.getId()),
                        new AgentDraftContext.TurnEntry("Không, đổi sang B002 lúc 08:30 ưu tiên cao trong 45 phút", postMidnight, ZONE.getId())
                ),
                List.of(),
                "Không, đổi sang B002 lúc 08:30 ưu tiên cao trong 45 phút",
                List.of(new CattleCodeLookup.Candidate(b001Id, "B001"), new CattleCodeLookup.Candidate(b002Id, "B002")),
                List.of(), List.of(), List.of(), List.of()
        );

        var draft = policy.validate("Không, đổi sang B002 lúc 08:30 ưu tiên cao trong 45 phút",
                new Propose("B002", "Vệ sinh chuồng", "2026-11-15T08:30", "HIGH", 45), ctx);

        assertThat(draft.cattleCode()).isEqualTo("B002");
        assertThat(draft.scheduledAt()).isEqualTo(LocalDateTime.of(2026, 11, 15, 8, 30));
        assertThat(draft.priority()).isEqualTo(Priority.HIGH);
        assertThat(draft.durationMinutes()).isEqualTo(45);
        assertThat(ctx.supportsEntityUuid(b002Id.toString())).isTrue();
        assertThat(ctx.supportsEntityUuid(b001Id.toString())).isFalse();
    }

    @Test
    void pronounResolutionWithSingleAndMultipleCandidatesBehavesFailClosed() {
        UUID b001Id = UUID.randomUUID();
        UUID b002Id = UUID.randomUUID();

        AgentDraftContext singleFocus = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("Kiểm tra sức khỏe B001", ANCHOR_NOW.minusMinutes(5), ZONE.getId())),
                "Vệ sinh cho nó ngày mai lúc 08:00 trong 20 phút",
                List.of(new CattleCodeLookup.Candidate(b001Id, "B001")),
                List.of(), List.of(), List.of(), List.of());

        var ok = policy.validate("Vệ sinh cho nó ngày mai lúc 08:00 trong 20 phút",
                new Propose("B001", "Vệ sinh", "2026-11-15T08:00", "NORMAL", 20), singleFocus);
        assertThat(ok.cattleCode()).isEqualTo("B001");

        AgentDraftContext ambiguousPronoun = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("So sánh B001 và B002 hôm qua", ANCHOR_NOW.minusMinutes(5), ZONE.getId())),
                "Vệ sinh cho nó ngày mai lúc 08:00 trong 20 phút",
                List.of(new CattleCodeLookup.Candidate(b001Id, "B001"), new CattleCodeLookup.Candidate(b002Id, "B002")),
                List.of(), List.of(), List.of(), List.of());

        assertThatThrownBy(() -> policy.validate("Vệ sinh cho nó ngày mai lúc 08:00 trong 20 phút",
                new Propose("B001", "Vệ sinh", "2026-11-15T08:00", "NORMAL", 20), ambiguousPronoun))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void conflictingCattleOrNegationOrCancellationRejectSafely() {
        UUID b001Id = UUID.randomUUID();
        UUID b002Id = UUID.randomUUID();

        AgentDraftContext unconfirmedSecondCow = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("Vệ sinh chuồng bò B001 ngày mai lúc 08:00 trong 30 phút", ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "cho bò B002 nữa",
                List.of(new CattleCodeLookup.Candidate(b001Id, "B001"), new CattleCodeLookup.Candidate(b002Id, "B002")),
                List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> policy.validate("cho bò B002 nữa",
                new Propose("B002", "Vệ sinh chuồng", "2026-11-15T08:00", "NORMAL", 30), unconfirmedSecondCow))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);

        AgentDraftContext cancelled = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("Vệ sinh B001 ngày mai lúc 08:00 trong 30 phút", ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "Thôi đừng tạo nữa",
                List.of(new CattleCodeLookup.Candidate(b001Id, "B001")),
                List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> policy.validate("Thôi đừng tạo nữa",
                new Propose("B001", "Vệ sinh", "2026-11-15T08:00", "NORMAL", 30), cancelled))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class)
                .satisfies(ex -> assertThat(((AgentDraftSourcePolicy.Rejected) ex).kind()).isEqualTo(AgentDraftSourcePolicy.Kind.UNSUPPORTED));
    }

    @Test
    void promptContextStripsPiiAndHidesAssigneesFromWorkers() {
        UUID barnId = UUID.randomUUID();
        UUID feedId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID strangerUuid = UUID.randomUUID();

        AgentDraftContext ownerCtx = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("secret@example.com bearer token abcdefghijklmnopqrst", ANCHOR_NOW.minusMinutes(3), ZONE.getId()),
                        new AgentDraftContext.TurnEntry("Cho ăn chuồng A thức ăn Cỏ voi 10 kg ngày mai", ANCHOR_NOW.minusMinutes(1), ZONE.getId())),
                "lúc 07:00 trong 20 phút",
                List.of(),
                List.of(new NamedCandidate(barnId, "Chuồng A")),
                List.of(),
                List.of(new FeedTypeLookup.Candidate(feedId, "Cỏ voi", "kg")),
                List.of(
                        new FarmAssigneeLookup.Candidate(memberId, "Nguyen Van A"),
                        new FarmAssigneeLookup.Candidate(UUID.randomUUID(), "leak@example.com")
                ));

        AgentDraftPromptContext ownerPrompt = ownerCtx.toPromptContext();
        assertThat(ownerPrompt.priorUserTurns()).containsExactly("Cho ăn chuồng A thức ăn Cỏ voi 10 kg ngày mai");
        assertThat(ownerPrompt.entityHints()).contains(
                new EntityHint("BARN", "Chuồng A", barnId.toString()),
                new EntityHint("FEED", "Cỏ voi", feedId.toString()),
                new EntityHint("ASSIGNEE", "Nguyen Van A", memberId.toString())
        );
        assertThat(ownerPrompt.entityHints()).noneMatch(h -> h.label().contains("@"));
        assertThat(ownerCtx.supportsEntityUuid(barnId.toString())).isTrue();
        assertThat(ownerCtx.supportsEntityUuid(strangerUuid.toString())).isFalse();

        AgentDraftContext workerCtx = baseContext(false,
                List.of(new AgentDraftContext.TurnEntry("Ghi nhận chăm sóc", ANCHOR_NOW.minusMinutes(1), ZONE.getId())),
                "hôm nay lúc 16:00",
                List.of(),
                List.of(new NamedCandidate(barnId, "Chuồng A")),
                List.of(),
                List.of(),
                List.of(new FarmAssigneeLookup.Candidate(memberId, "Nguyen Van A")));

        assertThat(workerCtx.toPromptContext().entityHints()).noneMatch(h -> "ASSIGNEE".equals(h.kind()));
        assertThat(workerCtx.supportsEntityUuid(memberId.toString())).isFalse();
    }

    @Test
    void multiTurnTypedFeedingAndDayPartClarificationPassAfterConcreteClockTime() throws Exception {
        UUID barnId = UUID.randomUUID();
        UUID feedId = UUID.randomUUID();
        AgentDraftContext ctx = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "Cho Chuồng A ăn 15 kg Cỏ voi một lần sáng mai trong 25 phút",
                        ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "lúc 07:30",
                List.of(),
                List.of(new NamedCandidate(barnId, "Chuồng A")),
                List.of(),
                List.of(new FeedTypeLookup.Candidate(feedId, "Cỏ voi", "kg")),
                List.of());

        String body = mapper.writeValueAsString(new java.util.LinkedHashMap<String, Object>() {{
            put("barnId", barnId.toString());
            put("feedTypeId", feedId.toString());
            put("plannedQuantity", 15);
            put("scheduledTime", "07:30");
            put("startDate", "2026-11-15");
            put("endDate", "2026-11-15");
            put("frequency", "ONCE");
            put("durationMinutes", 25);
        }});
        var validated = policy.validateTyped("lúc 07:30", new ProposeTyped("feeding_schedule.create", mapper.readTree(body)), ctx);
        assertThat(validated.toolName()).isEqualTo("feeding_schedule.create");
        assertThat(validated.candidate().get("startDate").asText()).isEqualTo("2026-11-15");
        assertThat(validated.candidate().get("scheduledTime").asText()).isEqualTo("07:30");
    }

    @Test
    void multiTurnNumericCorrectionsAndCrossTurnDayPartContradictionsWorkAsExpected() throws Exception {
        UUID barnId = UUID.randomUUID();
        UUID feedId = UUID.randomUUID();
        UUID cowId = UUID.randomUUID();

        // Feeding schedule numeric correction across turns: 15 kg -> "Không, đổi sang 20 kg"
        AgentDraftContext schedCorrected = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "Tạo lịch cho ăn một lần chuồng Chuồng A thức ăn Cỏ voi 15 kg ngày mai lúc 07:30 trong 25 phút",
                        ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "Không, đổi sang 20 kg",
                List.of(), List.of(new NamedCandidate(barnId, "Chuồng A")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feedId, "Cỏ voi", "kg")), List.of());
        var schedBody = new java.util.LinkedHashMap<String, Object>();
        schedBody.put("barnId", barnId.toString());
        schedBody.put("feedTypeId", feedId.toString());
        schedBody.put("plannedQuantity", 20);
        schedBody.put("scheduledTime", "07:30");
        schedBody.put("startDate", "2026-11-15");
        schedBody.put("endDate", "2026-11-15");
        schedBody.put("frequency", "ONCE");
        schedBody.put("durationMinutes", 25);
        assertThat(policy.validateTyped("Không, đổi sang 20 kg",
                new ProposeTyped("feeding_schedule.create", mapper.valueToTree(schedBody)), schedCorrected)
                .candidate().get("plannedQuantity").asInt()).isEqualTo(20);

        // Without correction cue, changing number across turns must fail closed.
        AgentDraftContext schedConflict = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "Tạo lịch cho ăn một lần chuồng Chuồng A thức ăn Cỏ voi 15 kg ngày mai lúc 07:30 trong 25 phút",
                        ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "20 kg",
                List.of(), List.of(new NamedCandidate(barnId, "Chuồng A")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feedId, "Cỏ voi", "kg")), List.of());
        assertThatThrownBy(() -> policy.validateTyped("20 kg",
                new ProposeTyped("feeding_schedule.create", mapper.valueToTree(schedBody)), schedConflict))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);

        // Feeding log numeric correction across turns: 10 kg -> "Sửa thành 12.5 kg"
        AgentDraftContext logCorrected = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "Ghi nhận cho ăn chuồng Chuồng A thức ăn Cỏ voi 10 kg hôm nay lúc 08:00",
                        ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "Sửa thành 12.5 kg",
                List.of(), List.of(new NamedCandidate(barnId, "Chuồng A")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feedId, "Cỏ voi", "kg")), List.of());
        var logBody = Map.of(
                "barnId", barnId.toString(),
                "feedTypeId", feedId.toString(),
                "actualQuantity", 12.5,
                "fedAt", "2026-11-14T08:00:00");
        assertThat(policy.validateTyped("Sửa thành 12.5 kg",
                new ProposeTyped("feeding_log.create", mapper.valueToTree(logBody)), logCorrected)
                .candidate().get("actualQuantity").asDouble()).isEqualTo(12.5);

        // Growth record numeric correction across turns: 350 kg -> "Không, đổi sang 362 kg"
        AgentDraftContext growthCorrected = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "Ghi nhận cân bò B001 350 kg hôm nay lúc 09:00",
                        ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "Không, đổi sang 362 kg",
                List.of(new CattleCodeLookup.Candidate(cowId, "B001")),
                List.of(), List.of(), List.of(), List.of());
        var growthBody = Map.of(
                "cattleId", cowId.toString(),
                "measuredAt", "2026-11-14T09:00:00",
                "weightKg", 362);
        assertThat(policy.validateTyped("Không, đổi sang 362 kg",
                new ProposeTyped("growth_record.create", mapper.valueToTree(growthBody)), growthCorrected)
                .candidate().get("weightKg").asInt()).isEqualTo(362);

        // Cross-turn day-part contradiction when turn 2 supplies a clock time with its own conflicting day-part ("20:00 tối" vs "sáng mai").
        AgentDraftContext dayPartConflict = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("Vệ sinh B001 sáng mai trong 30 phút", ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "lúc 20:00 tối",
                List.of(new CattleCodeLookup.Candidate(cowId, "B001")),
                List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> policy.validate("lúc 20:00 tối",
                new Propose("B001", "Vệ sinh", "2026-11-15T20:00", "NORMAL", 30), dayPartConflict))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);

        // Explicit correction overrides earlier AM day-part cleanly.
        AgentDraftContext dayPartCorrected = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry("Vệ sinh B001 sáng mai trong 30 phút", ANCHOR_NOW.minusMinutes(2), ZONE.getId())),
                "Không, đổi sang 20:00 tối",
                List.of(new CattleCodeLookup.Candidate(cowId, "B001")),
                List.of(), List.of(), List.of(), List.of());
        assertThat(policy.validate("Không, đổi sang 20:00 tối",
                new Propose("B001", "Vệ sinh", "2026-11-15T20:00", "NORMAL", 30), dayPartCorrected)
                .scheduledAt()).isEqualTo(java.time.LocalDateTime.of(2026, 11, 15, 20, 0));
    }

    @Test
    void multiTurnWorkTaskResolvesAfterPlannedFinishFollowUpAndRepeatedPrompt() throws Exception {
        UUID memberId = UUID.randomUUID();
        var body = Map.of(
                "title", "sửa ống nước",
                "assignedMembershipId", memberId.toString(),
                "scheduledAt", "2026-11-24T12:00:00",
                "dueAt", "2026-11-24T12:30:00",
                "busyUntil", "2026-11-24T12:30:00",
                "priority", "NORMAL");

        // Exact Fig 4.21 flow: Turn 1 had date only, Turn 2 gave start+deadline without busyUntil, Turn 3 answers busyUntil.
        AgentDraftContext conciseFollowUp = baseContext(true,
                List.of(
                        new AgentDraftContext.TurnEntry(
                                "giao việc cho thành viên " + memberId + " vào 2026-11-24 24/11/2026 sửa ống nước",
                                ANCHOR_NOW.minusMinutes(2), ZONE.getId()),
                        new AgentDraftContext.TurnEntry(
                                "sửa ống nước , thành viên " + memberId + " , 12:00 bắt đầu hạn 2026-11-24 12:30",
                                ANCHOR_NOW.minusMinutes(1), ZONE.getId())),
                "bận đến 2026-11-24 12:30",
                List.of(), List.of(), List.of(), List.of(),
                List.of(new FarmAssigneeLookup.Candidate(memberId, "Trần Văn Hùng")));

        var resolvedConcise = policy.validateTyped("bận đến 2026-11-24 12:30",
                new ProposeTyped("work_task.create", mapper.valueToTree(body)), conciseFollowUp);
        assertThat(resolvedConcise.toolName()).isEqualTo("work_task.create");
        assertThat(resolvedConcise.candidate().get("busyUntil").asText()).isEqualTo("2026-11-24T12:30:00");

        // Also passes when the user re-sends their full request with planned finish appended.
        String repeated = "sửa ống nước , thành viên " + memberId + " , 12:00 bắt đầu hạn 2026-11-24 12:30, kết thúc dự kiến 2026-11-24 12:30";
        AgentDraftContext repeatedFollowUp = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "sửa ống nước , thành viên " + memberId + " , 12:00 bắt đầu hạn 2026-11-24 12:30",
                        ANCHOR_NOW.minusMinutes(1), ZONE.getId())),
                repeated,
                List.of(), List.of(), List.of(), List.of(),
                List.of(new FarmAssigneeLookup.Candidate(memberId, "Trần Văn Hùng")));
        assertThat(policy.validateTyped(repeated,
                new ProposeTyped("work_task.create", mapper.valueToTree(body)), repeatedFollowUp).toolName())
                .isEqualTo("work_task.create");

        // Still fails closed if Turn 2 only repeats a bare date without a grounded finish cue.
        AgentDraftContext bareDateOnly = baseContext(true,
                List.of(new AgentDraftContext.TurnEntry(
                        "sửa ống nước , thành viên " + memberId + " , 12:00 bắt đầu hạn 2026-11-24 12:30",
                        ANCHOR_NOW.minusMinutes(1), ZONE.getId())),
                "ngày 24/11/2026",
                List.of(), List.of(), List.of(), List.of(),
                List.of(new FarmAssigneeLookup.Candidate(memberId, "Trần Văn Hùng")));
        assertThatThrownBy(() -> policy.validateTyped("ngày 24/11/2026",
                new ProposeTyped("work_task.create", mapper.valueToTree(body)), bareDateOnly))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void shortFinishKeepsStartAndDeadlineWhenThereIsOneGroundedDate() {
        UUID member = UUID.randomUUID();
        String original = "Giao việc Dọn máng ăn cho " + member
                + ", bắt đầu 2026-11-24 05:00, hạn 2026-11-24 08:00";
        String reply = "bận đến 06:45";
        var prior = List.of(new AgentDraftContext.TurnEntry(original, ANCHOR_NOW.minusMinutes(1), ZONE.getId()));
        var context = baseContext(true, prior, reply, List.of(), List.of(), List.of(), List.of(), List.of());
        var candidate = mapper.valueToTree(Map.of("title", "Dọn máng ăn", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-11-24T05:00", "dueAt", "2026-11-24T08:00",
                "busyUntil", "2026-11-24T06:45", "priority", "NORMAL"));
        var draft = policy.validateTyped(reply, new ProposeTyped("work_task.create", candidate), context);
        assertThat(draft.candidate().path("scheduledAt").asText()).isEqualTo("2026-11-24T05:00");
        assertThat(draft.candidate().path("dueAt").asText()).isEqualTo("2026-11-24T08:00");
        assertThat(draft.candidate().path("busyUntil").asText()).isEqualTo("2026-11-24T06:45");
    }

    @Test
    void shortFinishDoesNotAuthorizeGuessingADateAcrossMidnight() {
        UUID member = UUID.randomUUID();
        String original = "Giao việc Dọn máng ăn cho " + member
                + ", bắt đầu 2026-11-24 23:00, hạn 2026-11-25 08:00";
        var prior = List.of(new AgentDraftContext.TurnEntry(original, ANCHOR_NOW.minusMinutes(1), ZONE.getId()));
        var candidate = new ProposeTyped("work_task.create", mapper.valueToTree(Map.of(
                "title", "Dọn máng ăn", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-11-24T23:00", "dueAt", "2026-11-25T08:00",
                "busyUntil", "2026-11-25T01:15", "priority", "NORMAL")));

        String shortReply = "bận đến 01:15";
        var ambiguous = baseContext(true, prior, shortReply, List.of(), List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> policy.validateTyped(shortReply, candidate, ambiguous))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);

        String explicitReply = "bận đến 2026-11-25 01:15";
        var explicit = baseContext(true, prior, explicitReply, List.of(), List.of(), List.of(), List.of(), List.of());
        assertThat(policy.validateTyped(explicitReply, candidate, explicit).candidate().path("busyUntil").asText())
                .isEqualTo("2026-11-25T01:15");
    }

    @Test
    void correctingOnlyTheWorkFinishKeepsTheConfirmedStartAndDeadline() {
        UUID member = UUID.randomUUID();
        String original = "Giao việc Dọn máng ăn cho " + member
                + ", bắt đầu 2026-11-24 05:00, hạn 2026-11-24 08:00, bận đến 2026-11-24 06:00";
        var body = Map.of("title", "Dọn máng ăn", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-11-24T05:00:00", "dueAt", "2026-11-24T08:00:00",
                "busyUntil", "2026-11-24T06:45:00", "priority", "NORMAL");
        var prior = List.of(new AgentDraftContext.TurnEntry(original, ANCHOR_NOW.minusMinutes(1), ZONE.getId()));

        for (String correction : List.of("À, đổi giờ kết thúc sang 6h45", "Sửa giờ kết thúc thành 2026-11-24 6:45")) {
            var context = baseContext(true, prior, correction, List.of(), List.of(), List.of(), List.of(), List.of());
            var draft = policy.validateTyped(correction, new ProposeTyped("work_task.create", mapper.valueToTree(body)), context);
            assertThat(draft.candidate().path("scheduledAt").asText()).isEqualTo("2026-11-24T05:00:00");
            assertThat(draft.candidate().path("dueAt").asText()).isEqualTo("2026-11-24T08:00:00");
            assertThat(draft.candidate().path("busyUntil").asText()).isEqualTo("2026-11-24T06:45:00");

            var staleBody = new HashMap<>(body);
            staleBody.put("busyUntil", "2026-11-24T06:00:00");
            assertThatThrownBy(() -> policy.validateTyped(correction,
                    new ProposeTyped("work_task.create", mapper.valueToTree(staleBody)), context))
                    .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        }

        for (String ambiguous : List.of("Đổi giờ kết thúc sang 6h45 hoặc 7h", "Đổi giờ kết thúc sang 6:45+07:00")) {
            var context = baseContext(true, prior, ambiguous, List.of(), List.of(), List.of(), List.of(), List.of());
            assertThatThrownBy(() -> policy.validateTyped(ambiguous,
                    new ProposeTyped("work_task.create", mapper.valueToTree(body)), context))
                    .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        }
    }

    @Test
    void workWithAConfirmedStartAndDeadlineButNoFinishAsksOnlyForTheFinish() {
        UUID member = UUID.randomUUID();
        String request = "Giao việc Dọn máng ăn cho " + member + ", bắt đầu 2026-11-24 05:00, hạn 2026-11-24 08:00";
        var fields = new HashMap<>(Map.of(
                "title", "Dọn máng ăn", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-11-24T05:00:00", "dueAt", "2026-11-24T08:00:00",
                "busyUntil", "2026-11-24T08:00:00", "priority", "NORMAL"));
        var withInventedFinish = new ProposeTyped("work_task.create", mapper.valueToTree(fields));
        fields.remove("busyUntil");
        var withoutFinish = new ProposeTyped("work_task.create", mapper.valueToTree(fields));

        for (var candidate : List.of(withInventedFinish, withoutFinish)) {
            assertThatThrownBy(() -> policy.validateTyped(request, candidate))
                    .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class, error ->
                            assertThat(error.missingField()).isEqualTo(AgentActionDraftChoice.MissingField.BUSY_UNTIL));
        }
    }

    @Test
    void numberedBarnNameDoesNotBecomeASecondFeedingQuantity() {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        String text = "Lên lịch cho Chuồng số 1 ăn 2,5 kg Cỏ voi một lần lúc 08:00 ngày 15/11/2026, trong 30 phút";
        var context = baseContext(true, List.of(), text, List.of(),
                List.of(new NamedCandidate(barn, "Chuồng số 1")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feed, "Cỏ voi", "kg")), List.of());
        assertThat(policy.validateTyped(text, feedingChoice(barn, feed), context).candidate()
                .get("plannedQuantity").asDouble()).isEqualTo(2.5);
    }

    @Test
    void theEnglishFeedingSuggestionIsAcceptedAsWritten() {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        String text = "Schedule one 30-minute feeding of 2.5 kg of Hay for Pilot Barn at 08:00 on 15/11/2026";
        var context = baseContext(true, List.of(), text, List.of(),
                List.of(new NamedCandidate(barn, "Pilot Barn")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feed, "Hay", "kg")), List.of());
        assertThat(policy.validateTyped(text, feedingChoice(barn, feed), context).toolName())
                .isEqualTo("feeding_schedule.create");
    }

    @Test
    void feedingDoesNotTrustTheModelToPickOneOfTwoMatchingFeedTypes() {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        String text = "Lên lịch cho Chuồng A ăn 2,5 kg Cỏ voi một lần lúc 08:00 ngày 15/11/2026, trong 30 phút";
        var context = baseContext(true, List.of(), text, List.of(),
                List.of(new NamedCandidate(barn, "Chuồng A")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feed, "Cỏ voi", "kg"),
                        new FeedTypeLookup.Candidate(UUID.randomUUID(), "CỎ VOI", "kg")), List.of());
        assertThatThrownBy(() -> policy.validateTyped(text, feedingChoice(barn, feed), context))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class, error ->
                        assertThat(error.missingField()).isEqualTo(AgentActionDraftChoice.MissingField.FEED_TYPE));
    }

    @Test
    void feedingDoesNotAssumeAnUnstatedQuantityUnit() {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        String text = "Lên lịch cho Chuồng A ăn 2,5 Cỏ voi một lần lúc 08:00 ngày 15/11/2026, trong 30 phút";
        var context = baseContext(true, List.of(), text, List.of(),
                List.of(new NamedCandidate(barn, "Chuồng A")), List.of(),
                List.of(new FeedTypeLookup.Candidate(feed, "Cỏ voi", "kg")), List.of());
        assertThatThrownBy(() -> policy.validateTyped(text, feedingChoice(barn, feed), context))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class, error ->
                        assertThat(error.missingField()).isEqualTo(AgentActionDraftChoice.MissingField.FEED_QUANTITY_UNIT));
    }

    @Test
    void acceptsConfiguredNonKgUnitButDoesNotReinterpretKg() {
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        String approved = "Lên lịch cho Chuồng A ăn 2,5 bao Cám một lần lúc 08:00 ngày 15/11/2026, trong 30 phút";
        var candidates = List.of(new FeedTypeLookup.Candidate(feed, "Cám", "bao"));
        var barns = List.of(new NamedCandidate(barn, "Chuồng A"));
        var context = baseContext(true, List.of(), approved, List.of(), barns, List.of(), candidates, List.of());
        assertThat(policy.validateTyped(approved, feedingChoice(barn, feed), context).candidate()
                .path("plannedQuantity").asDouble()).isEqualTo(2.5);
        String wrongUnit = approved.replace("2,5 bao", "2,5 kg");
        var wrong = baseContext(true, List.of(), wrongUnit, List.of(), barns, List.of(), candidates, List.of());
        assertThatThrownBy(() -> policy.validateTyped(wrongUnit, feedingChoice(barn, feed), wrong))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class, error ->
                        assertThat(error.missingField()).isEqualTo(AgentActionDraftChoice.MissingField.FEED_QUANTITY_UNIT));
    }

    private ProposeTyped feedingChoice(UUID barn, UUID feed) {
        return new ProposeTyped("feeding_schedule.create", mapper.valueToTree(Map.of(
                "barnId", barn.toString(), "feedTypeId", feed.toString(), "plannedQuantity", 2.5,
                "scheduledTime", "08:00", "startDate", "2026-11-15", "endDate", "2026-11-15",
                "frequency", "ONCE", "durationMinutes", 30)));
    }

    private static AgentDraftContext baseContext(
            boolean owner,
            List<AgentDraftContext.TurnEntry> activeTurns,
            String currentText,
            List<CattleCodeLookup.Candidate> cattle,
            List<NamedCandidate> barns,
            List<NamedCandidate> batches,
            List<FeedTypeLookup.Candidate> feeds,
            List<FarmAssigneeLookup.Candidate> assignees) {
        return new AgentDraftContext(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                owner, !owner, ANCHOR_NOW, ZONE, 0L, activeTurns.size(), "OPEN",
                activeTurns, List.of(), currentText, cattle, barns, batches, feeds, assignees
        );
    }
}
