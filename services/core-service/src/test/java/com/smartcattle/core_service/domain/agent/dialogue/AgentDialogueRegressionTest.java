package com.smartcattle.core_service.domain.agent.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import java.util.Map;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

class AgentDialogueRegressionTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 16, 12, 0);
    private static final UUID MEMBER = UUID.randomUUID();
    private static final String TASK = "Giao thành viên " + MEMBER
            + " kiểm tra máng uống Chuồng A từ 15 giờ đến 15 giờ 30 2026-12-20";

    private AgentDraftContext reply(String text) {
        return new AgentDraftContext(null, null, null, true, false, NOW, ZONE, 1, 2, "OPEN",
                List.of(new AgentDraftContext.TurnEntry(TASK, NOW, ZONE.getId())), List.of(),
                text, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void onlyGeneralAdviceMayCarryForwardAndOnlyForFollowups() {
        var messages = new StaticMessageSource();
        var prior = new Message(UUID.randomUUID(), "ASSISTANT", "First: water. Second: shade.", null,
                Map.of("contextStatus", "GENERAL", "generation", "GENERATED"), ReplyKind.ADVICE, List.of(), null, null, null);
        var fallback = new Message(UUID.randomUUID(), "ASSISTANT", "Try again", null,
                Map.of("contextStatus", "GENERAL", "generation", "FALLBACK"), ReplyKind.ADVICE, List.of(), null, null, null);
        var read = new Message(UUID.randomUUID(), "ASSISTANT", "not public", null,
                Map.of("contextStatus", "RECORDED"), ReplyKind.ADVICE, List.of(), null, null, null);
        for (String prompt : List.of("Giải thích thêm ý thứ hai", "Còn ý thứ hai?", "What about the second one?")) {
            assertThat(AgentAdviceContext.extend(prompt, prior, messages)).contains("Second: shade.").endsWith(prompt);
            assertThat(AgentAdviceContext.extend(prompt, read, messages)).isEqualTo(prompt);
            assertThat(AgentAdviceContext.extend(prompt, fallback, messages)).isEqualTo(prompt);
        }
        assertThat(AgentAdviceContext.extend("Another topic", prior, messages)).isEqualTo("Another topic");
        for (String unrelated : List.of("Explain the costs of this farm", "What about the cow BO-001?",
                "Giải thích thêm ý thứ hai và giao việc cho An", "Còn cách tính giá bán?")) {
            assertThat(AgentAdviceContext.extend(unrelated, prior, messages)).isEqualTo(unrelated);
        }
        for (String followUp : List.of("And the second step?", "Please explain step 2.", "Giai thich them y thu hai",
                "Còn bước thứ hai thì sao?", "Nói rõ hơn được không?", "Giải thích bước 2")) {
            assertThat(AgentAdviceContext.extend(followUp, prior, messages)).contains("Second: shade.").endsWith(followUp);
        }
    }

    @Test
    void editingDoesNotTreatAnotherAssignmentOrQuestionAsAChange() {
        var task = new CreateRequest("Check gate", null, NOW.plusHours(1), NOW.plusHours(3),
                Priority.NORMAL, MEMBER, NOW.plusHours(2));
        var open = new WorkRevision(task, null);
        assertThat(open.accepts("Assign Alice to check water")).isFalse();
        assertThat(open.accepts("Change the deadline to 16:00?")).isFalse();
        var change = open.apply("Change the task to Clean gate and start at 13:15, finish at 14:20, deadline 15:40",
                NOW, unused -> null);
        assertThat(change.question()).isNull();
        assertThat(change.task()).isEqualTo(new CreateRequest("Clean gate", null, NOW.plusMinutes(75), NOW.plusMinutes(220),
                Priority.NORMAL, MEMBER, NOW.plusMinutes(140)));
        for (String edit : List.of("Change start to 13:15, start 13:45", "Đổi hạn sang 17:00, thành viên khác",
                "Change the deadline to 18:30, reassign to unknown")) {
            var invalid = open.apply(edit, NOW, unused -> null);
            assertThat(invalid.question()).isNotNull();
            assertThat(invalid.task()).isEqualTo(task);
        }
    }

    @Test
    void deadlineClarificationRetainsOnlyValidatedFieldsAndAcceptsNaturalCorrections() {
        var day = NOW.toLocalDate().plusDays(2);
        var task = new CreateRequest("rửa máng uống", "Chuồng A", day.atTime(16, 30),
                day.atTime(17, 15), Priority.NORMAL, MEMBER, day.atTime(17, 0));
        var pending = new WorkRevision(task, null).apply("Đổi hạn chót thành 16:00", NOW, unused -> null);
        assertThat(pending.question()).isEqualTo("deadline-early");
        for (var reply : List.of("Vậy hạn chót là 17:30 ngày 18/12/2026 nhé",
                "Then set the deadline to 17:30.", "17:30", "Vậy 17:30 nhé")) {
            assertThat(pending.accepts(reply)).as(reply).isTrue();
            var edited = pending.apply(reply, NOW, unused -> null);
            assertThat(edited.question()).as(reply).isNull();
            assertThat(edited.task()).isEqualTo(new CreateRequest("rửa máng uống", "Chuồng A",
                    day.atTime(16, 30), day.atTime(17, 30), Priority.NORMAL, MEMBER, day.atTime(17, 0)));
        }
        assertThat(pending.task()).isEqualTo(task);
        assertThat(pending.accepts("Vậy giao việc mới cho An lúc 17:30")).isFalse();
        assertThat(pending.accepts("Then assign Alice to check water")).isFalse();
    }

    @Test
    void invalidTimelineCannotSmuggleOtherFieldChangesIntoTheNextEdit() {
        var task = new CreateRequest("Check gate", null, NOW.plusHours(1), NOW.plusHours(3),
                Priority.NORMAL, MEMBER, NOW.plusHours(2));
        var invalid = new WorkRevision(task, null).apply(
                "Change title to Inspect gate, finish 12:30", NOW, unused -> null);
        assertThat(invalid.task()).isEqualTo(task);
        var corrected = invalid.apply("deadline 15:30", NOW, unused -> null);
        assertThat(corrected.task().title()).isEqualTo("Check gate");
        assertThat(corrected.task().dueAt()).isEqualTo(NOW.plusMinutes(210));
    }

    @Test
    void relativeDeadlineNeedsAnAnchorNotAnotherGenericDeadlineQuestion() {
        for (String text : List.of("hạn 50 phút", "deadline in 50 minutes", "50 phút")) {
            var q = WorkDraftChecks.nextQuestion(reply(text), true);
            assertThat(q.key()).isEqualTo("deadline-anchor");
            assertThat(q.args()).contains("15:50", "16:20");
        }
    }

    @Test
    void deadlineBeforeFinishIsRejectedButMatchingFinishIsValid() {
        assertThat(WorkDraftChecks.nextQuestion(reply("hạn 15:10"), true).key()).isEqualTo("deadline-early");
        assertThat(WorkDraftChecks.nextQuestion(reply("deadline 15:30"), true)).isNull();
    }
}
