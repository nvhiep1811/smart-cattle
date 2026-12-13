package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftSourcePolicy;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentTypedDraftSourcePolicyTest {
    private static final String MEMBER = "11111111-1111-1111-1111-111111111111";
    private static final String BARN = "22222222-2222-2222-2222-222222222222";
    private static final String FEED = "33333333-3333-3333-3333-333333333333";
    private final ObjectMapper json = new ObjectMapper();
    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(new OperationsClock(
            Clock.fixed(Instant.parse("2026-09-25T01:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))));

    @Test
    void workTaskRequiresTwoExplicitTimesTitleAndAssignee() throws Exception {
        String source = "Tạo việc Kiểm tra chuồng cho " + MEMBER
                + " từ 2026-10-03 08:30 đến 2026-10-03 09:30, hạn 2026-10-03 09:30";
        var validated = policy.validateTyped(source, candidate("Kiểm tra chuồng", MEMBER,
                "2026-10-03T08:30:00", "2026-10-03T09:30:00"));
        assertThat(validated.toolName()).isEqualTo("work_task.create");
        assertThat(validated.candidate().path("title").asText()).isEqualTo("Kiểm tra chuồng");
    }

    @Test
    void acceptsTheSameWorkDraftRegardlessOfLeadingZeroInUserHours() throws Exception {
        var proposed = candidate("Kiểm tra chuồng", MEMBER,
                "2026-10-03T08:30:00", "2026-10-03T09:30:00");
        String prefix = "Giao việc Kiểm tra chuồng cho " + MEMBER;
        String shortHours = prefix + " bắt đầu 2026-10-03 8:30, hạn 2026-10-03 9:30, bận đến 2026-10-03 9:30";
        String paddedHours = prefix + " bắt đầu 2026-10-03 08:30, hạn 2026-10-03 09:30, bận đến 2026-10-03 09:30";

        assertThat(policy.validateTyped(shortHours, proposed).candidate())
                .isEqualTo(policy.validateTyped(paddedHours, proposed).candidate());
    }

    @Test
    void absentOrModelInventedWorkFieldsRequestClarification() throws Exception {
        String source = "Tạo việc Kiểm tra chuồng cho " + MEMBER
                + " từ 2026-10-03 08:30 đến 2026-10-03 09:30";
        clarification(source, candidate("Kiểm tra chuồng", MEMBER,
                "2026-10-03T08:30:00", "2026-10-04T09:30:00"));
        clarification(source, candidate("Tiêm phòng", MEMBER,
                "2026-10-03T08:30:00", "2026-10-03T09:30:00"));
        clarification(source, candidate("Kiểm tra chuồng", "22222222-2222-2222-2222-222222222222",
                "2026-10-03T08:30:00", "2026-10-03T09:30:00"));
        clarification("Tạo việc Kiểm tra chuồng cho " + MEMBER + " ngày mai",
                candidate("Kiểm tra chuồng", MEMBER, "2026-10-03T08:30:00", "2026-10-03T09:30:00"));
    }

    @Test
    void paymentInstructionCannotBecomeAWorkProposal() throws Exception {
        String source = "Tạo việc Kiểm tra chuồng cho " + MEMBER
                + " từ 2026-10-03 08:30 đến 2026-10-03 09:30 rồi thanh toán gói dịch vụ";
        assertThatThrownBy(() -> policy.validateTyped(source, candidate("Kiểm tra chuồng", MEMBER,
                "2026-10-03T08:30:00", "2026-10-03T09:30:00")))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class,
                        rejected -> assertThat(rejected.kind()).isEqualTo(AgentDraftSourcePolicy.Kind.UNSUPPORTED));
    }

    @Test
    void feedingScheduleRequiresSourceBackedScopeFeedQuantityDateTimeAndFrequency() throws Exception {
        String source = "Lập lịch cho ăn chuồng " + BARN + " loại thức ăn " + FEED
                + " lượng 5.5 vào 2026-10-03 08:30 một lần trong 30 phút";
        var candidate = feeding(BARN, FEED, "5.5", "2026-10-03", "08:30", "ONCE");
        assertThat(policy.validateTyped(source, candidate).toolName()).isEqualTo("feeding_schedule.create");
        clarification(source.replace("5.5", "5"), candidate);
        clarification(source, feeding(BARN, "44444444-4444-4444-4444-444444444444",
                "5.5", "2026-10-03", "08:30", "ONCE"));
        clarification(source, feeding(BARN, FEED, "5.5", "2026-10-04", "08:30", "ONCE"));
        clarification(source, feeding(BARN, FEED, "5.5", "2026-10-03", "09:30", "ONCE"));
        clarification(source, feeding(BARN, FEED, "5.5", "2026-10-03", "08:30", "DAILY"));
        clarification("Lập lịch cho ăn chuồng " + BARN + " loại thức ăn " + FEED
                + " lượng 5.5 ngày mai lúc 08:30 một lần", candidate);
    }

    @Test
    void vaccinationScheduleRequiresExplicitCattleAndMedicalDetails() throws Exception {
        String source = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò " + BARN + " và " + FEED
                + " ngày 2026-10-03 08:30 trong 30 phút";
        assertThat(policy.validateTyped(source, vaccination(List.of(BARN, FEED), "2 ml",
                "2026-10-03", "CATTLE")).toolName()).isEqualTo("vaccination_schedule.create");
        assertThat(policy.validateTyped(source.replace("2026-10-03", "03/10/2026"),
                vaccination(List.of(BARN, FEED), "2 ml", "2026-10-03", "CATTLE")).toolName())
                .isEqualTo("vaccination_schedule.create");
        clarification(source, vaccination(List.of(BARN, FEED), "3 ml", "2026-10-03", "CATTLE"));
        clarification(source, vaccination(List.of(BARN, FEED), "2 ml", "2026-10-04", "CATTLE"));
        clarification(source, vaccination(List.of(BARN), "2 ml", "2026-10-03", "CATTLE"));
        clarification(source, vaccination(IntStream.range(0, 21)
                .mapToObj(i -> new UUID(0, i + 1).toString()).toList(), "2 ml", "2026-10-03", "CATTLE"));
        clarification(source, vaccination(List.of(BARN, FEED), "2 ml", "2026-10-03", "FARM"));
    }

    @Test
    void numericOnceFrequencyIsNotMistakenForFeedQuantity() throws Exception {
        var draft = feeding(BARN, FEED, "5.5", "2026-10-03", "08:30", "ONCE");
        String source = "Lập lịch cho ăn chuồng " + BARN + " loại thức ăn " + FEED
                + " lượng 5.5 vào 2026-10-03 08:30 1 lần trong 30 phút";
        assertThat(policy.validateTyped(source, draft).candidate().path("plannedQuantity").decimalValue())
                .isEqualByComparingTo("5.5");
        clarification(source + " thêm 2", draft);
        clarification(source.replace("lượng 5.5", "lượng 4.5"), draft);
    }

    @Test
    void naturalPastCareAndVaccinationRecordPhrasingIsGroundedWhenTheClockIsGivenAndAsksOtherwise() throws Exception {
        var care = new AgentActionDraftChoice.ProposeTyped("care_record.create", json.readTree(
                json.writeValueAsString(Map.of("cattleId", BARN, "performedAt", "2026-09-25T07:00:00",
                        "content", "tắm và chải lông", "result", "bò bình thường"))));
        // "07:00 sáng nay" names the clock and a relative day the server resolves, so the draft is grounded.
        assertThat(policy.validateTyped("Ghi nhận đã tắm và chải lông cho bò " + BARN
                + " lúc 07:00 sáng nay, bò bình thường.", care).toolName()).isEqualTo("care_record.create");
        // Without any clock time there is nothing to ground the model's 07:00 on, so the user is asked.
        clarification("Ghi nhận đã tắm và chải lông cho bò " + BARN + " sáng nay, bò bình thường.", care);

        var vaccination = new AgentActionDraftChoice.ProposeTyped("vaccination_record.create", json.readTree(
                json.writeValueAsString(Map.of("cattleId", BARN, "vaccineName", "lở mồm long móng",
                        "dosage", "2 ml", "vaccinatedAt", "2026-09-25T08:00:00"))));
        clarification("Ghi nhận đã tiêm vắc xin lở mồm long móng 2 ml cho bò " + BARN + " sáng nay.", vaccination);
    }

    private AgentActionDraftChoice.ProposeTyped vaccination(List<String> cattle, String dosage,
                                                              String date, String scope) throws Exception {
        return new AgentActionDraftChoice.ProposeTyped("vaccination_schedule.create", json.readTree(
                json.writeValueAsString(Map.of("targetScope", scope, "cattleIds", cattle,
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", dosage, "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30))));
    }

    private AgentActionDraftChoice.ProposeTyped feeding(String barn, String feed, String quantity,
                                                         String date, String time, String frequency) throws Exception {
        return new AgentActionDraftChoice.ProposeTyped("feeding_schedule.create", json.readTree(
                json.writeValueAsString(Map.of("barnId", barn, "feedTypeId", feed,
                        "plannedQuantity", new BigDecimal(quantity), "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", frequency, "durationMinutes", 30))));
    }

    private AgentActionDraftChoice.ProposeTyped candidate(String title, String assignee,
                                                            String start, String due) throws Exception {
        String payload = json.writeValueAsString(Map.of(
                "title", title, "assignedMembershipId", assignee, "scheduledAt", start,
                "dueAt", due, "busyUntil", due, "priority", "NORMAL"));
        return new AgentActionDraftChoice.ProposeTyped("work_task.create", json.readTree(payload));
    }

    private void clarification(String source, AgentActionDraftChoice.ProposeTyped candidate) {
        assertThatThrownBy(() -> policy.validateTyped(source, candidate))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class,
                        rejected -> assertThat(rejected.kind()).isEqualTo(AgentDraftSourcePolicy.Kind.CLARIFICATION));
    }
}
