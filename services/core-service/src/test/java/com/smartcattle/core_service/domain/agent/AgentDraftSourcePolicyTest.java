package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftSourcePolicy;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentDraftSourcePolicyTest {
    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(new OperationsClock(
            Clock.fixed(Instant.parse("2026-09-25T01:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))));

    @Test
    void acceptsVietnameseFullYearDateAndDefaultsPriority() {
        var draft = policy.validate("Lên lịch vệ sinh chuồng cho BO-01 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh chuồng", "2026-10-03T08:30", null));
        assertThat(draft.priority()).isEqualTo(Priority.NORMAL);
        assertThat(draft.scheduledAt()).hasToString("2026-10-03T08:30");
    }

    @Test
    void acceptsIsoFullYearDateAndTime() {
        assertThat(policy.validate("Inspect BO-01 2026-10-03 08:30 trong 30 phút",
                choice("BO-01", "Inspect barn", "2026-10-03T08:30", "HIGH")).priority())
                .isEqualTo(Priority.NORMAL);
        assertThat(policy.validate("Inspect BO-01 with high priority 2026-10-03 08:30 trong 30 phút",
                choice("BO-01", "Inspect barn", "2026-10-03T08:30", "NORMAL")).priority())
                .isEqualTo(Priority.HIGH);
    }

    @Test
    void neverPersistsModelInventedTaskOrPriority() {
        var draft = policy.validate("Vệ sinh chuồng cho BO-01 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh chuồng và ngừng cho ăn một ngày", "2026-10-03T08:30", "URGENT"));
        assertThat(draft.taskContent()).isEqualTo("Vệ sinh chuồng");
        assertThat(draft.priority()).isEqualTo(Priority.NORMAL);
    }

    @Test
    void rejectsDateYearAsUnstatedCattleCode() {
        rejects("Vệ sinh chuồng ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("2026", "Vệ sinh chuồng", "2026-10-03T08:30", null));
        rejects("Vệ sinh chuồng ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("08:30", "Vệ sinh chuồng", "2026-10-03T08:30", null));
        assertThat(policy.validate("Vệ sinh bò 08:30 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("08:30", "Vệ sinh", "2026-10-03T08:30", null)).cattleCode())
                .isEqualTo("08:30");
    }

    @Test
    void rejectsMultipleRoutineActionsInOneDraft() {
        rejects("Vệ sinh và chăm sóc BO-01 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh và chăm sóc", "2026-10-03T08:30", null));
        var compound = policy.validate(
                "Tạo lịch chăm sóc vệ sinh móng cho bò BO-01 lúc 09:00 ngày 03/10/2026, khoảng 30 phút.",
                choice("BO-01", "chăm sóc vệ sinh móng", "2026-10-03T09:00", null));
        assertThat(compound.cattleCode()).isEqualTo("BO-01");
        assertThat(compound.scheduledAt()).hasToString("2026-10-03T09:00");
    }

    @Test
    void rejectsMissingOrInventedDateTime() {
        String shortDate = "Vệ sinh BO-01 03/10 lúc 08:30 trong 30 phút";
        assertThat(policy.validate(shortDate, choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null))
                .scheduledAt()).hasToString("2026-10-03T08:30");
        rejects(shortDate, choice("BO-01", "Vệ sinh", "2027-10-03T08:30", null));
        rejects(shortDate, choice("BO-01", "Vệ sinh", "2026-10-04T08:30", null));
        rejects("Vệ sinh BO-01 03/10 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 ngày mai lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 ngày 03/10/2026 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-04T08:30", null));
        rejects("Vệ sinh BO-01 03/10/2026 lúc 08:30 và 04/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 ngày 03/10/2026 lúc 08:30 hoặc 04/10/2026 trong 30 phút",
                choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
    }

    @Test
    void rejectsAbsentCodeAndPastTime() {
        rejects("Vệ sinh chuồng 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 03/09/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-09-03T08:30", null));
    }

    @Test
    void rejectsClinicalAndBarnWideRequests() {
        assertThatThrownBy(() -> policy.validate("Kê đơn thuốc cho BO-01 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Chăm sóc", "2026-10-03T08:30", null)))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class,
                        rejected -> assertThat(rejected.kind()).isEqualTo(AgentDraftSourcePolicy.Kind.UNSUPPORTED));
        rejects("Give medication to BO-01 2026-10-03 08:30 trong 30 phút", choice("BO-01", "Care", "2026-10-03T08:30", null));
        rejects("Vệ sinh cả chuồng cho BO-01 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        unsupported("Vệ sinh BO-01 rồi xóa hồ sơ ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        unsupported("Clean BO-01 and sell it 2026-10-03 08:30 trong 30 phút",
                choice("BO-01", "Clean barn", "2026-10-03T08:30", null));
        unsupported("Vệ sinh BO-01 và phân công nhân viên ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
        unsupported("Vệ sinh BO-01 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh và xóa hồ sơ", "2026-10-03T08:30", null));
        unsupported("Lên lịch chăm sóc và tiêm phòng cho BO-01 ngày 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Chăm sóc và tiêm phòng", "2026-10-03T08:30", null));
    }

    @Test
    void rejectsRelativeDateEvenWhenAnExplicitDateAlsoAppears() {
        rejects("Vệ sinh BO-01 ngày mai 03/10/2026 lúc 08:30 trong 30 phút",
                choice("BO-01", "Vệ sinh", "2026-10-03T08:30", null));
    }

    @Test
    void rejectsInvalidPriorityOrOverlongTask() {
        rejects("Vệ sinh BO-01 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", "2026-10-03T08:30", "CRITICAL"));
        rejects("Vệ sinh BO-01 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "A".repeat(2001), "2026-10-03T08:30", null));
        rejects("Vệ sinh BO-01 03/10/2026 lúc 08:30 trong 30 phút", choice("BO-01", "Vệ sinh", null, null));
    }

    private AgentActionDraftChoice.Propose choice(String code, String task, String at, String priority) {
        return new AgentActionDraftChoice.Propose(code, task, at, priority, 30);
    }

    private void rejects(String source, AgentActionDraftChoice.Propose proposal) {
        assertThatThrownBy(() -> policy.validate(source, proposal)).isInstanceOf(AppException.class);
    }

    private void unsupported(String source, AgentActionDraftChoice.Propose proposal) {
        assertThatThrownBy(() -> policy.validate(source, proposal))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class,
                        rejected -> assertThat(rejected.kind()).isEqualTo(AgentDraftSourcePolicy.Kind.UNSUPPORTED));
    }
}
