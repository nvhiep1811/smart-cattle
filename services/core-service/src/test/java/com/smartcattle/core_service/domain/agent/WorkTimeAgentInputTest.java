package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftSourcePolicy;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;

import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkTimeAgentInputTest {
    private final AgentDraftSourcePolicy source = new AgentDraftSourcePolicy(new OperationsClock(
            Clock.fixed(Instant.parse("2026-09-25T01:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))));
    private final JsonMapper json = JsonMapper.builder().build();
    private String call(String name, String args) {
        return "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"functionCall\":{\"name\":\""
                + name + "\",\"args\":" + args + "}}]}}]}";
    }

    @Test void rejectsCareDraftWithoutExplicitDuration() {
        assertThatThrownBy(() -> source.validate("Vệ sinh BO-01 2026-10-03 08:30",
                new AgentActionDraftChoice.Propose("BO-01", "Vệ sinh", "2026-10-03T08:30", null)))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test void acceptsExplicitCareDurationAndGroundsItInUnits() {
        var choice = (AgentActionDraftChoice.Propose) new GeminiActionDraftDecoder().decode(call("propose_care_schedule",
                "{\"cattleCode\":\"BO-01\",\"taskContent\":\"Vệ sinh\",\"scheduledAt\":\"2026-10-03T08:30\",\"durationMinutes\":30}"));
        assertThat(source.validate("Vệ sinh BO-01 2026-10-03 08:30 trong 30 phút", choice)).isNotNull();
        assertThatThrownBy(() -> source.validate("Vệ sinh BO-01 2026-10-03 08:30 số 30", choice))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        assertThatThrownBy(() -> source.validate("Vệ sinh BO-01 2026-10-03 08:30 trong 20 phút", choice))
                .isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test void storedCareAcceptsDurationButLegacyIsReadable() {
        var input = new ActionPayloadCodec(json);
        assertThat(input.parse(json.readTree("{\"durationMinutes\":30}")).toString()).contains("durationMinutes=30");
        assertThat(input.parse(json.readTree("{}"))).isNotNull();
        for (String value : new String[]{"30.0", "\"30\"", "true", "0", "1441"}) {
            assertThatThrownBy(() -> input.parse(json.readTree("{\"durationMinutes\":" + value + "}")))
                    .isInstanceOf(AppException.class);
        }
    }

    @Test void providerCanAskForMissingTimingInsteadOfInventingIt() {
        for (String field : new String[]{"DURATION_MINUTES", "BUSY_UNTIL", "SCHEDULED_TIME"}) {
            assertThat(new GeminiActionDraftDecoder().decode(call("no_action",
                    "{\"reason\":\"MISSING_DETAILS\",\"missingField\":\"" + field + "\"}")))
                    .isInstanceOf(AgentActionDraftChoice.NoAction.class);
        }
    }

    @Test void feedingDurationIsNotMistakenForFeedQuantity() {
        String barn="11111111-1111-1111-1111-111111111111", feed="22222222-2222-2222-2222-222222222222";
        String args="{\"barnId\":\""+barn+"\",\"feedTypeId\":\""+feed+"\",\"plannedQuantity\":12,\"scheduledTime\":\"08:30\",\"startDate\":\"2026-10-03\",\"endDate\":\"2026-10-03\",\"frequency\":\"ONCE\",\"durationMinutes\":30}";
        var choice=(AgentActionDraftChoice.ProposeTyped)new GeminiActionDraftDecoder().decode(call("propose_feeding_schedule",args));
        assertThat(source.validateTyped("Cho ăn một lần chuồng "+barn+" thức ăn "+feed+" 12 kg 2026-10-03 08:30 trong 30 phút",choice)).isNotNull();
        assertThatThrownBy(()->source.validateTyped("Cho ăn một lần chuồng "+barn+" thức ăn "+feed+" 12 kg 2026-10-03 08:30",choice)).isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test void workBusyUntilNeedsItsOwnGroundedTimestamp() {
        String member="33333333-3333-3333-3333-333333333333";
        String args="{\"title\":\"Kiểm tra\",\"scheduledAt\":\"2026-10-03T08:30\",\"busyUntil\":\"2026-10-03T09:00\",\"dueAt\":\"2026-10-03T12:00\",\"priority\":\"NORMAL\",\"assignedMembershipId\":\""+member+"\"}";
        var choice=(AgentActionDraftChoice.ProposeTyped)new GeminiActionDraftDecoder().decode(call("propose_work_task",args));
        assertThat(source.validateTyped("Kiểm tra cho "+member+" bắt đầu 2026-10-03 08:30 kết thúc 2026-10-03 09:00 hạn 2026-10-03 12:00",choice)).isNotNull();
        assertThatThrownBy(()->source.validateTyped("Kiểm tra cho "+member+" bắt đầu 2026-10-03 08:30 hạn 2026-10-03 12:00",choice)).isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
    }

    @Test void equalDeadlineAndFinishStillRequireIndependentFinishGrounding() {
        String member="33333333-3333-3333-3333-333333333333";
        String args="{\"title\":\"Kiểm tra\",\"scheduledAt\":\"2026-10-03T08:30\",\"busyUntil\":\"2026-10-03T12:00\",\"dueAt\":\"2026-10-03T12:00\",\"priority\":\"NORMAL\",\"assignedMembershipId\":\""+member+"\"}";
        var choice=(AgentActionDraftChoice.ProposeTyped)new GeminiActionDraftDecoder().decode(call("propose_work_task",args));
        assertThatThrownBy(()->source.validateTyped("Kiểm tra cho "+member+" bắt đầu 2026-10-03 08:30 hạn 2026-10-03 12:00",choice)).isInstanceOf(AgentDraftSourcePolicy.Rejected.class);
        assertThat(source.validateTyped("Kiểm tra cho "+member+" bắt đầu 2026-10-03 08:30 kết thúc 2026-10-03 12:00 hạn 2026-10-03 12:00",choice)).isNotNull();
    }
}
