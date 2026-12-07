package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentDraftDateSnapTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 6, 23, 40);
    private static final String CATTLE = "00000000-0000-0000-0000-000000000001";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(new OperationsClock(
            Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE)));

    private static AgentDraftContext ctx(String text) {
        return AgentDraftContext.singleTurn(text, NOW, ZONE);
    }

    private static AgentActionDraftChoice.ProposeTyped typed(String tool, String json) throws Exception {
        return new AgentActionDraftChoice.ProposeTyped(tool, JSON.readTree(json));
    }

    private static JsonNode snapped(AgentActionDraftChoice choice, AgentDraftContext context) {
        return ((AgentActionDraftChoice.ProposeTyped) AgentDraftDateSnap.apply(choice, context)).candidate();
    }

    @Test
    void yesterdayRecordsAndMovesKeepTheGroundedDayAndTheModelClockTime() throws Exception {
        var growth = typed("growth_record.create", "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-12-04T16:00\",\"weightKg\":245}");
        assertThat(snapped(growth, ctx("Ghi cân nặng bò hôm qua lúc 16:00, 245 kg")).get("measuredAt").asText())
                .isEqualTo("2026-12-05T16:00");
        var move = typed("cattle_movement.create", "{\"cattleId\":\"" + CATTLE + "\",\"movedAt\":\"2026-12-04T09:00\"}");
        assertThat(snapped(move, ctx("chuyển bò sang chuồng Xanh hôm qua lúc 9 giờ sáng")).get("movedAt").asText())
                .isEqualTo("2026-12-05T09:00");
    }

    @Test
    void workTaskThreeTimesMoveTogetherToTheGroundedDay() throws Exception {
        var work = typed("work_task.create", "{\"scheduledAt\":\"2026-12-10T13:00\",\"busyUntil\":\"2026-12-10T14:00\","
                + "\"dueAt\":\"2026-12-10T16:00\",\"title\":\"x\"}");
        JsonNode out = snapped(work, ctx("Ngày kia giao việc, bắt đầu 1 giờ chiều, dự kiến làm xong lúc 2 giờ chiều, hạn chót 4 giờ chiều."));
        assertThat(out.get("scheduledAt").asText()).isEqualTo("2026-12-08T13:00");
        assertThat(out.get("busyUntil").asText()).isEqualTo("2026-12-08T14:00");
        assertThat(out.get("dueAt").asText()).isEqualTo("2026-12-08T16:00");
    }

    @Test
    void workTaskIsLeftAloneWhenOneOfItsTimesIsNotInTheUsersText() throws Exception {
        var work = typed("work_task.create", "{\"scheduledAt\":\"2026-12-10T13:00\",\"busyUntil\":\"2026-12-10T15:30\","
                + "\"dueAt\":\"2026-12-10T16:00\"}");
        assertThat(AgentDraftDateSnap.apply(work, ctx("Ngày kia bắt đầu 1 giờ chiều, hạn chót 4 giờ chiều."))).isSameAs(work);
    }

    @Test
    void onceFeedingMovesStartAndEndButDailyFeedingKeepsItsOwnEndDate() throws Exception {
        var once = typed("feeding_schedule.create", "{\"startDate\":\"2026-12-08\",\"endDate\":\"2026-12-08\","
                + "\"scheduledTime\":\"07:00\",\"frequency\":\"ONCE\"}");
        JsonNode out = snapped(once, ctx("Cho Chuồng Vàng ăn 6 kg cỏ khô 7:00 ngày mai, một lần trong 25 phút"));
        assertThat(out.get("startDate").asText()).isEqualTo("2026-12-07");
        assertThat(out.get("endDate").asText()).isEqualTo("2026-12-07");
        var daily = typed("feeding_schedule.create", "{\"startDate\":\"2026-12-07\",\"endDate\":\"2026-12-20\","
                + "\"scheduledTime\":\"07:00\",\"frequency\":\"DAILY\"}");
        assertThat(AgentDraftDateSnap.apply(daily, ctx("Cho Chuồng Vàng ăn 6 kg cỏ khô 7:00 ngày mai, mỗi ngày"))).isSameAs(daily);
    }

    @Test
    void carePlanDateIsSnappedToo() {
        var care = new AgentActionDraftChoice.Propose("BO-002", "kiểm tra chuồng", "2026-12-09T08:30", null, 40);
        var out = (AgentActionDraftChoice.Propose) AgentDraftDateSnap.apply(care, ctx("kiểm tra chuồng BO-002 lúc 8:30 ngày kia, 40 phút"));
        assertThat(out.scheduledAt()).isEqualTo("2026-12-08T08:30");
        assertThat(out.durationMinutes()).isEqualTo(40);
    }

    @Test
    void nothingChangesWhenTheValueIsAlreadyRightTheClockDiffersOrTwoDaysAreGrounded() throws Exception {
        var right = typed("growth_record.create", "{\"measuredAt\":\"2026-12-05T16:00\"}");
        assertThat(AgentDraftDateSnap.apply(right, ctx("hôm qua lúc 16:00"))).isSameAs(right);
        var wrongClock = typed("growth_record.create", "{\"measuredAt\":\"2026-12-04T17:00\"}");
        assertThat(AgentDraftDateSnap.apply(wrongClock, ctx("hôm qua lúc 16:00"))).isSameAs(wrongClock);
        var twoDays = typed("growth_record.create", "{\"measuredAt\":\"2026-12-04T16:00\"}");
        assertThat(AgentDraftDateSnap.apply(twoDays, ctx("hôm qua lúc 16:00 hoặc hôm kia lúc 16:00"))).isSameAs(twoDays);
        assertThat(AgentDraftDateSnap.apply(twoDays, null)).isSameAs(twoDays);
    }

    @Test
    void policyStillRejectsWrongDirectionAndAcceptsTheRepairedYesterday() throws Exception {
        String ok = "Ghi cân bò " + CATTLE + " hôm qua lúc 16:00, cân nặng 245 kg";
        var shifted = typed("growth_record.create", "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-12-04T16:00\",\"weightKg\":245}");
        var repaired = AgentDraftDateSnap.apply(shifted, ctx(ok));
        assertThatCode(() -> policy.validateTyped(ok, (AgentActionDraftChoice.ProposeTyped) repaired, ctx(ok))).doesNotThrowAnyException();
        // A weight "recorded" for tomorrow is still a future record after the snap, so it is still rejected.
        String future = "Ghi cân bò " + CATTLE + " ngày mai lúc 16:00, cân nặng 245 kg";
        var future2 = typed("growth_record.create", "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-12-08T16:00\",\"weightKg\":245}");
        var snappedFuture = (AgentActionDraftChoice.ProposeTyped) AgentDraftDateSnap.apply(future2, ctx(future));
        assertThat(snappedFuture.candidate().get("measuredAt").asText()).isEqualTo("2026-12-07T16:00");
        assertThatThrownBy(() -> policy.validateTyped(future, snappedFuture, ctx(future))).isInstanceOf(AppException.class);
    }
}
