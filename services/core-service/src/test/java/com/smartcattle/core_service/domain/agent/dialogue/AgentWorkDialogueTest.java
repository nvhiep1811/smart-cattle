package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Propose;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup.Candidate;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentWorkDialogueTest {
    private static final LocalDateTime NOW = LocalDateTime.parse("2026-12-13T09:00");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final UUID member = UUID.randomUUID();
    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(
            new OperationsClock(Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE)));

    private ProposeTyped work(String end) {
        return new ProposeTyped("work_task.create", new ObjectMapper().valueToTree(Map.of(
                "title", "Tắm bò", "priority", "NORMAL", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-12-14T20:00", "busyUntil", "2026-12-14T" + end, "dueAt", "2026-12-14T21:00")));
    }

    @Test
    void rangeEndIsNotAutomaticallyADeadline() {
        String source = "Giao việc Tắm bò cho " + member + " vào 14/12 từ 20:00 đến 21:00";
        assertThatThrownBy(() -> policy.validateTyped(source, work("21:00")))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        assertThat(policy.validateTyped(source + ", hạn 21:00", work("21:00")).toolName())
                .isEqualTo("work_task.create");
    }

    @Test
    void careDateVariantsMatchTheSameCowAndTimeOnly() {
        for (String date : List.of("14/12", "ngày 14/12", "14/12/2026", "2026-12-14", "ngày mai")) {
            String text = "Lên lịch vệ sinh chuồng cho BHX-B2-061 " + date + " lúc 08:30 trong 30 phút";
            var choice = new Propose(
                    "BHX-B2-061", "Vệ sinh chuồng", "2026-12-14T08:30", "NORMAL", 30);
            assertThat(policy.validate(text, choice).scheduledAt()).isEqualTo("2026-12-14T08:30");
            assertThatThrownBy(() -> policy.validate(text.replace("08:30", "08:45"), choice))
                    .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        }
    }

    @Test
    void replyToPastStartReplacesTheOldTime() {
        var prior = new AgentDraftContext.TurnEntry("Vệ sinh bò B001 12/12 lúc 08:30", NOW, ZONE.getId());
        var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 1, "OPEN",
                List.of(prior), List.of(), "14/12/2026 lúc 09:30", List.of(), List.of(), List.of(), List.of(), List.of());
        assertThat(draft.resolveTemporalTimeline().resolvedDateTimes()).containsExactly(LocalDateTime.parse("2026-12-14T09:30"));
        assertThat(WorkDraftChecks.nextQuestion(draft, false)).isNull();
    }

    @Test
    void dateAloneCompletesTheClockFromAnOpenDraft() {
        var prior = new AgentDraftContext.TurnEntry("Vệ sinh bò B001 lúc 08:30", NOW, ZONE.getId());
        for (String reply : List.of("14/12", "on 14/12", "ngày 14/12", "14/12 lúc 08:30")) {
            var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 1, "OPEN",
                    List.of(prior), List.of(), reply, List.of(), List.of(), List.of(), List.of(), List.of());
            assertThat(draft.resolveTemporalTimeline().resolvedDateTimes()).as(reply)
                    .containsExactly(LocalDateTime.parse("2026-12-14T08:30"));
            assertThat(WorkDraftChecks.nextQuestion(draft, false)).as(reply).isNull();
        }
    }

    @Test
    void missingAssigneePastAndCompetingDatesStillNeedClarification() {
        var future = AgentDraftContext.singleTurn("Giao việc Tắm bò 14/12 lúc 08:30", NOW, ZONE);
        assertThat(WorkDraftChecks.nextQuestion(future, true).key()).isEqualTo("assignee");
        var past = AgentDraftContext.singleTurn("Vệ sinh bò B001 13/12 lúc 08:30", NOW, ZONE);
        assertThat(WorkDraftChecks.nextQuestion(past, false).key()).isEqualTo("past");
        var conflict = AgentDraftContext.singleTurn("Vệ sinh bò B001 hôm nay 14/12 lúc 08:30", NOW, ZONE);
        assertThat(WorkDraftChecks.nextQuestion(conflict, false).key()).isEqualTo("conflict");
    }

    @Test
    void aCompactTimeRangeHasAnEndNotJustAStart() {
        for (String input : List.of("14/12 08:30-09:00", "14/12 lúc 08:30 – 09:00", "on 14/12 from 08:30-09:00")) {
            var draft = AgentDraftContext.singleTurn(input, NOW, ZONE);
            var timeline = draft.resolveWorkTemporalTimeline();
            assertThat(timeline.resolvedDateTimes()).as(input).containsExactly(
                    LocalDateTime.parse("2026-12-14T08:30"), LocalDateTime.parse("2026-12-14T09:00"));
            assertThat(timeline.times().getLast().rangeCue()).isTrue();
        }
    }

    @Test
    void aShortDateSupportsWorkButDoesNotInventADeadline() {
        String input = "Giao việc Tắm bò cho " + member + " vào 14/12 bắt đầu 20:00, mất 30 phút";
        assertThat(policy.validateTyped(input + ", hạn 21:00", work("20:30")).toolName()).isEqualTo("work_task.create");
        assertThatThrownBy(() -> policy.validateTyped(input, work("20:30")))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void explicitMinutesGroundOnlyTheExactFinishNotTheDeadline() {
        String input = "Giao việc Tắm bò cho " + member + " vào 2026-12-14 bắt đầu 20:00, mất 30 phút, hạn 21:00";
        assertThat(policy.validateTyped(input, work("20:30")).toolName()).isEqualTo("work_task.create");
        assertThatThrownBy(() -> policy.validateTyped(input, work("20:40"))).isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        assertThatThrownBy(() -> policy.validateTyped(input.replace(", hạn 21:00", ""), work("20:30")))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void modelCannotChooseBetweenTwoNamesakes() {
        String input = "Giao việc Tắm bò cho An vào 2026-12-14 bắt đầu 20:00, xong 20:30, hạn 21:00";
        var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 0, "OPEN",
                List.of(), List.of(), input, List.of(), List.of(), List.of(), List.of(),
                List.of(new Candidate(member, "An"), new Candidate(UUID.randomUUID(), "An")));
        assertThatThrownBy(() -> policy.validateTyped(input, work("20:30"), draft))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void englishTimeRangeSurvivesADateOnlyReplyAndExplicitDeadline() {
        String assignment = "Assign Trần Quốc Bảo to check ditch from 15:00 to 15:30 p.m.";
        var turn = new AgentDraftContext.TurnEntry(assignment, NOW, ZONE.getId());
        var day = new AgentDraftContext.TurnEntry("ngày 15/12/2026", NOW, ZONE.getId());
        var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 2, "OPEN",
                List.of(turn, day), List.of(), "hạn 16:30", List.of(), List.of(), List.of(), List.of(),
                List.of(new Candidate(member, "Trần Quốc Bảo")));
        var choice = new ProposeTyped("work_task.create", new ObjectMapper().valueToTree(Map.of(
                "title", "check ditch", "priority", "NORMAL", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-12-15T15:00", "busyUntil", "2026-12-15T15:30", "dueAt", "2026-12-15T16:30")));
        assertThat(policy.validateTyped(draft.currentText(), choice, draft).toolName()).isEqualTo("work_task.create");
    }

    @Test
    void aShortDeadlineReplyCompletesTheDurationDraft() {
        var turn = new AgentDraftContext.TurnEntry("Giao việc Tắm bò cho thành viên " + member
                + " vào 2026-12-14 bắt đầu 20:00, mất 30 phút", NOW, ZONE.getId());
        var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 1, "OPEN",
                List.of(turn), List.of(), "hạn 21:00", List.of(), List.of(), List.of(), List.of(), List.of());
        assertThat(policy.validateTyped(draft.currentText(), work("20:30"), draft).toolName()).isEqualTo("work_task.create");
        assertThatThrownBy(() -> policy.validateTyped(draft.currentText(), work("21:00"), draft))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test
    void dottedPeriodsAreNotVietnameseMinutes() {
        var draft = AgentDraftContext.singleTurn("Assign A tomorrow from 3:00 p.m. to 3:30 p.m.",
                NOW, ZoneId.of("Asia/Ho_Chi_Minh"));
        assertThat(draft.resolveWorkTemporalTimeline().resolvedDateTimes())
                .containsExactly(NOW.plusDays(1).withHour(15), NOW.plusDays(1).withHour(15).withMinute(30));
        assertThat(AgentInputNormalizer.normalize("mất 30p")).isEqualTo("mất 30 phút");
    }
}
