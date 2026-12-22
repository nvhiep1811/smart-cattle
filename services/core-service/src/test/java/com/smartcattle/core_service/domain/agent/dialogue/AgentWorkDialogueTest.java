package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.Propose;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup.Candidate;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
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

    @Test
    void naturalDeadlineEditsUseTheSavedDeadlineNotTheFinishOrTheCurrentTime() {
        var day = NOW.toLocalDate().plusDays(1);
        var task = new CreateRequest("Dọn máng", "Chuồng A", day.atTime(15, 0), day.atTime(16, 0),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        for (var edit : List.of("Cho hạn thêm 15 phút nữa, các thông tin còn lại giữ nguyên nhé",
                "cho han them 15 phut nua, cac thong tin con lai giu nguyen nhe",
                "Dời hạn thêm 15 phút nữa, các thông tin còn lại giữ nguyên nhé",
                "Gia hạn thêm 15 phút giúp mình", "Doi han chot thanh 16:15", "Hạn chót là 16:15 nhé",
                "Vay doi han chot thanh 16:15")) {
            assertThat(open.accepts(edit)).as(edit).isTrue();
            var revised = open.apply(edit, NOW, unused -> null);
            assertThat(revised.question()).as(edit).isNull();
            assertThat(revised.task()).as(edit).isEqualTo(new CreateRequest("Dọn máng", "Chuồng A",
                    day.atTime(15, 0), day.atTime(16, 15), Priority.NORMAL, member, day.atTime(15, 30)));
        }
        for (var invalid : List.of("Cho hạn thêm 15 phút từ lúc bắt đầu", "Cho hạn thêm 0 phút",
                "Cho hạn thêm 15 phút nữa, đổi người làm", "Doi han chot thanh 25:91")) {
            assertThat(open.accepts(invalid)).as(invalid).isTrue();
            var rejected = open.apply(invalid, NOW, unused -> null);
            assertThat(rejected.question()).as(invalid).isNotNull();
            assertThat(rejected.task()).isEqualTo(task);
        }
        assertThat(open.accepts("Cho hạn thêm 15 phút được không?")).isFalse();
        assertThat(open.accepts("Cho tôi xem việc quá hạn")).isFalse();
        assertThat(open.accepts("A task for the new worker")).isFalse();
    }

    @Test
    void conversationalDeadlineEditRejectsEarlyTimeWithoutDiscardingTheProposal() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(17, 15),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        for (var edit : List.of("Thôi, đổi hạn chót thành 15:15 ngày 23/12 nhé, giữ nguyên giờ làm.",
                "Thoi, doi han chot thanh 15:15 ngay 23/12 nhe, giu nguyen gio lam.")) {
            assertThat(open.accepts(edit)).as(edit).isTrue();
            assertThat(open.apply(edit, NOW, unused -> null)).as(edit)
                    .isEqualTo(new WorkRevision(task, "deadline-early"));
        }
    }

    @Test
    void preservingTheRestOfTheDraftChangesOnlyTheRequestedDeadline() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(17, 15),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        var edit = "Khoan, chỉ sửa hạn chót thành 16:45 thôi, giữ nguyên bản nháp vừa tạo nhé.";
        assertThat(open.accepts(edit)).isTrue();
        assertThat(open.apply(edit, NOW, unused -> null)).isEqualTo(new WorkRevision(
                new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(16, 45),
                        Priority.NORMAL, member, day.atTime(15, 30)), null));
        for (var bad : List.of("Chỉ sửa hạn chót thành 16:45 thôi, giữ nguyên giờ làm, đổi người làm",
                "Chỉ sửa hạn chót thành 16:45, giữ nguyên giờ làm 17:30",
                "Chỉ đổi hạn thành 16:30 ngày 31/02 nhé, giữ nguyên giờ làm.")) {
            assertThat(open.apply(bad, NOW, unused -> null).task()).as(bad).isEqualTo(task);
        }
    }

    @Test
    void spokenClockIsBoundToTheAwaitedDeadlineOnly() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(16, 45),
                Priority.NORMAL, member, day.atTime(15, 30));
        var waiting = new WorkRevision(task, "deadline-early");
        for (var reply : List.of("Vậy cho hạn 16 giờ 30 nhé.", "16 giờ 30", "Vay cho han 16 gio 30 nhe",
                "16 gio 30 phut", "16h30", "16:30")) {
            assertThat(waiting.accepts(reply)).as(reply).isTrue();
            assertThat(waiting.apply(reply, NOW, unused -> null)).as(reply).isEqualTo(new WorkRevision(
                    new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(16, 30),
                            Priority.NORMAL, member, day.atTime(15, 30)), null));
        }
        assertThat(new WorkRevision(task, null).accepts("16 giờ 30")).isFalse();
        assertThat(waiting.accepts("4 giờ 30 pm")).isFalse();
        assertThat(waiting.accepts("16 giờ 30 hay 17 giờ 30?")).isFalse();
        assertThat(waiting.accepts("Mai giao Bình dọn chuồng lúc 16 giờ 30")).isFalse();
        assertThat(waiting.apply("Cho hạn 16 giờ 75 nhé", NOW, unused -> null).task()).isEqualTo(task);
    }

    @Test
    void revisionUnderstandsSpokenClocksWithoutEditingOtherFields() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", null, day.atTime(15, 0), day.atTime(17, 15),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        for (var edit : List.of("Đổi hạn chót sang 16 giờ rưỡi", "Đổi hạn chót sang bốn giờ rưỡi chiều",
                "Cho hạn 16h30p", "Cho hạn 16g30", "Vậy cho hạn 4 giờ rưỡi chiều nhé.")) {
            assertThat(open.accepts(edit)).as(edit).isTrue();
            var result = open.apply(edit, NOW, unused -> null);
            assertThat(result.question()).as(edit).isNull();
            assertThat(result.task().dueAt()).as(edit).isEqualTo(day.atTime(16, 30));
        }
        var waiting = new WorkRevision(task, "deadline-early");
        for (var reply : List.of("17 giờ kém 15", "17 gio kem 15", "Cho han 17 gio kem 15")) {
            assertThat(waiting.accepts(reply)).as(reply).isTrue();
            var result = waiting.apply(reply, NOW, unused -> null);
            assertThat(result.question()).as(reply).isNull();
            assertThat(result.task().dueAt()).as(reply).isEqualTo(day.atTime(16, 45));
        }
        assertThat(waiting.accepts("17 gio kem 90")).isFalse();
        for (var reply : List.of("17 giờ", "17g", "17h", "17 gio nhe", "lúc 5 giờ chiều", "5 gio chieu")) {
            assertThat(open.accepts(reply)).as(reply).isFalse();
            assertThat(waiting.accepts(reply)).as(reply).isTrue();
            assertThat(waiting.apply(reply, NOW, unused -> null).task().dueAt()).as(reply)
                    .isEqualTo(day.atTime(17, 0));
        }
        assertThat(open.accepts("Cho hạn 17 giờ")).isTrue();
        assertThat(open.apply("Cho hạn 17 giờ", NOW, unused -> null).task().dueAt()).isEqualTo(day.atTime(17, 0));
        assertThat(waiting.accepts("17")).isFalse();
        assertThat(waiting.accepts("17 giờ rồi xem lịch")).isFalse();
        assertThat(open.apply("Đổi hạn sang 16:30:25 ngày 24/12", NOW, unused -> null).task().dueAt())
                .isEqualTo(day.plusDays(1).atTime(16, 30, 25));
    }

    @Test
    void incompleteTemporalParsesCannotSilentlyReuseAnOldDateOrRoundTheClock() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", null, day.atTime(15, 0), day.atTime(17, 15),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        for (var value : List.of("16:30 ngày 24-12", "16:30 ngày 24.12", "16:30 ngày 24/12/26",
                "16:30 sau 2 ngày", "16:30 ngày hai mươi bốn tháng mười hai", "16 giờ 30 phút 25 giây",
                "16:30:75", "16 giờ kém 90", "16:30 ngày 24/12/2026 thêm 20 phút")) {
            var result = open.apply("Đổi hạn chót sang " + value, NOW, unused -> null);
            assertThat(result.question()).as(value).isNotNull();
            assertThat(result.task()).as(value).isEqualTo(task);
        }
        for (var value : List.of("24/12/2026 16:30", "16:30 ngày 24-12-2026", "16:30 ngày 24.12.2026",
                "16:30 ngày 24 tháng 12 năm 2026", "16:30 2026-12-24")) {
            var result = open.apply("Đổi hạn chót sang " + value, NOW, unused -> null);
            assertThat(result.task().dueAt()).as(value).isEqualTo(day.plusDays(1).atTime(16, 30));
        }
    }

    @Test
    void restatingTheSameWorkerEditsOnlyTheDeadlineAndNeverReassigns() {
        var day = NOW.toLocalDate().plusDays(10);
        var task = new CreateRequest("Dọn máng", "Chuồng B", day.atTime(15, 0), day.atTime(17, 0),
                Priority.NORMAL, member, day.atTime(15, 30));
        var open = new WorkRevision(task, null);
        for (var edit : List.of("Vẫn Lô Văn A, chỉ đổi hạn hoàn thành thành 17:15 ngày 23/12/2026 thôi",
                "Van Lo Van A, chi doi han chot sang 17h15 ngay 23/12/2026 nhe")) {
            assertThat(open.accepts(edit)).as(edit).isTrue();
            var revised = open.apply(edit, NOW, name -> new Candidate(member, "Lô Văn A"));
            assertThat(revised.question()).isNull();
            assertThat(revised.task()).isEqualTo(new CreateRequest("Dọn máng", "Chuồng B",
                    day.atTime(15, 0), day.atTime(17, 15), Priority.NORMAL, member, day.atTime(15, 30)));
            var mismatch = open.apply(edit, NOW, name -> new Candidate(UUID.randomUUID(), "Lô Văn A"));
            assertThat(mismatch.task()).isEqualTo(task);
            assertThat(mismatch.question()).isNotNull();
            assertThat(open.apply(edit, NOW, name -> null).question()).isNotNull();
        }
        var tomorrow = open.apply("Chỉ đổi hạn thành 17:15 ngày 24/12/2026", NOW, unused -> null);
        assertThat(tomorrow.task().dueAt()).isEqualTo(day.plusDays(1).atTime(17, 15));
        for (var bad : List.of("Chỉ đổi hạn thành 17:15 ngày 31/02/2027",
                "Chỉ đổi hạn thành 17:15 ngày 23/12/2026, 18:00")) {
            var refused = open.apply(bad, NOW, unused -> null);
            assertThat(refused.question()).as(bad).isNotNull();
            assertThat(refused.task()).isEqualTo(task);
        }
    }

    @Test
    void shortSpokenFinishUsesTheStartPeriodButStillRequiresADeadline() {
        var text = "Giao việc dọn máng cho An ngày mai, bắt đầu lúc 3 giờ chiều, dự kiến xong lúc 3 rưỡi";
        var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 0, "OPEN",
                List.of(), List.of(), text, List.of(), List.of(), List.of(), List.of(),
                List.of(new Candidate(member, "An")));
        var question = WorkDraftChecks.nextQuestion(draft, true);
        assertThat(question.key()).isEqualTo("deadline");
        assertThat(question.args()).contains("15:30, 14/12/2026");
        assertThat(WorkDraftChecks.deadlineReply(draft, "16:00")).isEqualTo("deadline 16:00");
    }

    @Test
    void shortFinishNeedsAnAdjacentStartPeriodAndDoesNotOverrideExplicitClocks() {
        for (var phrase : List.of("bat dau luc 3 gio chieu, du kien xong luc 3 ruoi",
                "bắt đầu 3 giờ chiều, kết thúc 3 rưỡi")) {
            var parsed = AgentRelativeTimeParser.parse(AgentInputNormalizer.normalize(phrase), NOW);
            assertThat(parsed.times()).extracting(t -> t.time().toString()).containsExactly("15:00", "15:30");
        }
        for (var ambiguous : List.of("bắt đầu 3 giờ, xong 3 rưỡi", "bắt đầu 3 giờ chiều. Xong 3 rưỡi",
                "bắt đầu 3 giờ chiều, xong 3 rưỡi kg")) {
            var parsed = AgentRelativeTimeParser.parse(AgentInputNormalizer.normalize(ambiguous), NOW);
            assertThat(parsed.times()).as(ambiguous).hasSize(1);
        }
        var explicit = AgentInputNormalizer.normalize("bắt đầu 3 giờ chiều, xong 3 rưỡi sáng");
        assertThat(AgentRelativeTimeParser.parse(explicit, NOW).times())
                .extracting(t -> t.time().toString()).containsExactly("15:00", "03:30");
    }

    private ProposeTyped work(String end) {
        return new ProposeTyped("work_task.create", new ObjectMapper().valueToTree(Map.of(
                "title", "Tắm bò", "priority", "NORMAL", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-12-14T20:00", "busyUntil", "2026-12-14T" + end, "dueAt", "2026-12-14T21:00")));
    }

    @Test
    void deadlineShiftUsesOnlyTheCurrentDeadlineAndPreservesTheOtherFields() {
        var day = NOW.toLocalDate().plusDays(1);
        var task = new CreateRequest("Dọn máng", "Chuồng A", day.atTime(7, 0), day.atTime(8, 0),
                Priority.NORMAL, member, day.atTime(7, 45));
        var original = new WorkRevision(task, null);
        for (var text : List.of("Khoan, dời hạn chót thêm 15 phút thôi, mấy cái kia giữ nguyên nha.",
                "doi han chot them 15 phut", "Hạn +15 phút", "Dời hạn 15 phút", "Extend the deadline by 15 minutes")) {
            assertThat(original.accepts(text)).as(text).isTrue();
            var updated = original.apply(text, NOW, unused -> null);
            assertThat(updated.question()).as(text).isNull();
            assertThat(updated.task()).isEqualTo(new CreateRequest("Dọn máng", "Chuồng A",
                    day.atTime(7, 0), day.atTime(8, 15), Priority.NORMAL, member, day.atTime(7, 45)));
            assertThat(updated.apply(text, NOW, unused -> null).task().dueAt()).isEqualTo(day.atTime(8, 30));
        }
        for (var text : List.of("Hạn 15 phút", "Dời hạn thêm 0 phút", "Dời hạn thêm 15 phút, đổi ngày",
                "Dời hạn thêm 15 phút từ lúc bắt đầu", "Đổi hạn thêm 15 phút lúc 17:30")) {
            var invalid = original.apply(text, NOW, unused -> null);
            assertThat(invalid.question()).as(text).isNotNull();
            assertThat(invalid.task()).isEqualTo(task);
        }
    }

    @Test
    void webTemplateAndTrailingSpokenLabelsGroundTheSameThreeSlots() {
        var choice = new ProposeTyped("work_task.create", new ObjectMapper().valueToTree(Map.of(
                "title", "dọn máng ăn", "priority", "NORMAL", "assignedMembershipId", member.toString(),
                "scheduledAt", "2026-12-14T07:00", "busyUntil", "2026-12-14T07:45", "dueAt", "2026-12-14T08:00")));
        for (String source : List.of(
                "Nhờ thành viên " + member + " dọn máng ăn, bắt đầu 14/12/2026 lúc 07:00, hạn 14/12/2026 lúc 08:00, bận đến 14/12/2026 lúc 07:45.",
                "Nhờ thành viên " + member + " dọn máng ăn, bắt đầu 14/12/2026 lúc 07:00, dự kiến xong 14/12/2026 lúc 07:45, hạn 14/12/2026 lúc 08:00.",
                "Dọn máng ăn cho thành viên " + member + " đó. Mai 7 giờ sáng bắt đầu, 7 giờ 45 làm xong, chậm nhất 8 giờ nhé.")) {
            var draft = AgentDraftContext.singleTurn(source, NOW, ZONE);
            assertThat(WorkDraftChecks.nextQuestion(draft, true)).as(source).isNull();
            assertThat(policy.validateTyped(source, choice, draft).toolName()).isEqualTo("work_task.create");
        }
    }

    @Test
    void aSpokenHalfHourReplyGroundsDurationButNotDeadline() {
        var turn = new AgentDraftContext.TurnEntry("Mai nhờ anh An dọn máng", NOW, ZONE.getId());
        for (var text : List.of("4 rưỡi chiều, nửa tiếng", "bốn rưỡi chiều, làm nửa tiếng", "4 ruoi chieu, nua tieng")) {
            var draft = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 0L, 2, "OPEN",
                    List.of(turn), List.of(), text, List.of(), List.of(), List.of(), List.of(),
                    List.of(new Candidate(member, "An")));
            assertThat(WorkDraftChecks.isAssignment(turn.text())).isTrue();
            var question = WorkDraftChecks.nextQuestion(draft, true);
            assertThat(question).as(text).isNotNull();
            assertThat(question.key()).isEqualTo("deadline");
            assertThat(question.args()).contains("17:00, 14/12/2026");
            var answered = new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 1L, 4, "OPEN",
                    draft.timelineTurns(), List.of(), WorkDraftChecks.deadlineReply(draft, "17:15"),
                    List.of(), List.of(), List.of(), List.of(), draft.assigneeCandidates());
            var choice = new ProposeTyped("work_task.create", new ObjectMapper().valueToTree(Map.of(
                    "title", "dọn máng", "priority", "NORMAL", "assignedMembershipId", member.toString(),
                    "scheduledAt", "2026-12-14T16:30", "busyUntil", "2026-12-14T17:00", "dueAt", "2026-12-14T17:15")));
            assertThat(policy.validateTyped(answered.currentText(), choice, answered).toolName()).isEqualTo("work_task.create");
        }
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
