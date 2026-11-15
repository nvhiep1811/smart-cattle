package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice.ProposeTyped;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Unit tests for single-cattle ambiguity rejection (F1) and sale-plan weight/price binding (F2). */
class AgentDraftHardeningPolicyTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 14, 8, 0);

    private final ObjectMapper json = new ObjectMapper();
    private final AgentDraftSourcePolicy policy = new AgentDraftSourcePolicy(
            new OperationsClock(Clock.fixed(Instant.parse("2026-11-14T01:00:00Z"), ZONE)));

    private final UUID farmId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();
    private final UUID cow1Id = UUID.randomUUID();
    private final UUID cow2Id = UUID.randomUUID();
    private final UUID barnId = UUID.randomUUID();

    private AgentDraftContext contextFor(String text) {
        return new AgentDraftContext(
                farmId, actorId, conversationId, true, false, NOW, ZONE, 0L, 1, "COMPLETED",
                List.of(), List.of(), text,
                List.of(
                        new CattleCodeLookup.Candidate(cow1Id, "SC-26001"),
                        new CattleCodeLookup.Candidate(cow2Id, "SC-26002")),
                List.of(new CatalogLookup.NamedCandidate(barnId, "Chuồng A")),
                List.of(), List.of(), List.of());
    }

    @Test
    void singleCattleTypedDraftsRejectAmbiguousMultiCattleContextWhileMultiCattleToolsRemainSupported() throws Exception {
        String ambigGrowth = "Ghi nhận cân nặng 450 kg hôm nay lúc 07:30 cho bò SC-26001 hoặc SC-26002";
        var growthDraft = new ProposeTyped("growth_record.create", json.readTree(json.writeValueAsString(Map.of(
                "cattleId", cow1Id.toString(),
                "weightKg", new BigDecimal("450"),
                "measuredAt", "2026-11-14T07:30:00"))));
        clarification(ambigGrowth, growthDraft);
        assertThat(policy.validateTyped("Ghi nhận cân nặng 450 kg hôm nay lúc 07:30 cho bò SC-26001",
                growthDraft, contextFor("Ghi nhận cân nặng 450 kg hôm nay lúc 07:30 cho bò SC-26001"))
                .toolName()).isEqualTo("growth_record.create");

        String ambigMove = "Chuyển chuồng bò SC-26001 và SC-26002 sang Chuồng A hôm nay lúc 07:30 lý do chuyển đàn";
        var moveDraft = new ProposeTyped("cattle_movement.create", json.readTree(json.writeValueAsString(Map.of(
                "cattleId", cow1Id.toString(),
                "toBarnId", barnId.toString(),
                "movedAt", "2026-11-14T07:30:00",
                "reason", "chuyển đàn"))));
        clarification(ambigMove, moveDraft);
        assertThat(policy.validateTyped("Chuyển chuồng bò SC-26001 sang Chuồng A hôm nay lúc 07:30 lý do chuyển đàn",
                moveDraft, contextFor("Chuyển chuồng bò SC-26001 sang Chuồng A hôm nay lúc 07:30 lý do chuyển đàn"))
                .toolName()).isEqualTo("cattle_movement.create");

        String ambigCare = "Ghi nhận chăm sóc tắm rửa sạch sẽ cho bò SC-26001 và SC-26002 lúc 07:30 hôm nay kết quả bình thường";
        var careDraft = new ProposeTyped("care_record.create", json.readTree(json.writeValueAsString(Map.of(
                "cattleId", cow1Id.toString(),
                "performedAt", "2026-11-14T07:30:00",
                "content", "tắm rửa sạch sẽ",
                "result", "bình thường"))));
        clarification(ambigCare, careDraft);
        assertThat(policy.validateTyped("Ghi nhận chăm sóc tắm rửa sạch sẽ cho bò SC-26001 lúc 07:30 hôm nay kết quả bình thường",
                careDraft, contextFor("Ghi nhận chăm sóc tắm rửa sạch sẽ cho bò SC-26001 lúc 07:30 hôm nay kết quả bình thường"))
                .toolName()).isEqualTo("care_record.create");

        String ambigVaxRecord = "Ghi nhận đã tiêm phòng vắc xin VaxA liều 2 ml lúc 07:30 hôm nay cho bò SC-26001 và SC-26002";
        var vaxRecordDraft = new ProposeTyped("vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                "cattleId", cow1Id.toString(),
                "vaccineName", "VaxA",
                "dosage", "2 ml",
                "vaccinatedAt", "2026-11-14T07:30:00"))));
        clarification(ambigVaxRecord, vaxRecordDraft);
        assertThat(policy.validateTyped("Ghi nhận đã tiêm phòng vắc xin VaxA liều 2 ml lúc 07:30 hôm nay cho bò SC-26001",
                vaxRecordDraft, contextFor("Ghi nhận đã tiêm phòng vắc xin VaxA liều 2 ml lúc 07:30 hôm nay cho bò SC-26001"))
                .toolName()).isEqualTo("vaccination_record.create");

        // Multi-cattle vaccination_schedule.create continues to accept multiple cattle IDs.
        String multiVaxSched = "Tạo lịch tiêm phòng vắc xin VaxA phòng LSD liều 2 ml cho bò SC-26001 và SC-26002 ngày 2026-11-20 lúc 08:30 trong 30 phút";
        var vaxSchedDraft = new ProposeTyped("vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                "targetScope", "CATTLE",
                "cattleIds", List.of(cow1Id.toString(), cow2Id.toString()),
                "vaccineName", "VaxA",
                "preventedDisease", "LSD",
                "plannedDosage", "2 ml",
                "scheduledDate", "2026-11-20",
                "scheduledTime", "08:30",
                "durationMinutes", 30))));
        assertThat(policy.validateTyped(multiVaxSched, vaxSchedDraft, contextFor(multiVaxSched))
                .toolName()).isEqualTo("vaccination_schedule.create");
    }

    @Test
    void salePlanRejectsSwappedWeightAndPriceAcrossFieldsAndAcrossAnimals() throws Exception {
        String singlePrompt = "Lập kế hoạch xuất bán Đợt C ngày 2026-11-20 cho bò SC-26001 khối lượng 200 kg, đơn giá 90000 VND/kg";
        var swappedSingle = new ProposeTyped("sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                "name", "Đợt C",
                "expectedSaleDate", "2026-11-20",
                "items", List.of(Map.of(
                        "cattleId", cow1Id.toString(),
                        "expectedWeightKg", 90000,
                        "expectedPricePerKg", 200,
                        "preparationStatus", "PLANNED"))))));
        clarification(singlePrompt, swappedSingle);

        var validSingle = new ProposeTyped("sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                "name", "Đợt C",
                "expectedSaleDate", "2026-11-20",
                "items", List.of(Map.of(
                        "cattleId", cow1Id.toString(),
                        "expectedWeightKg", 200,
                        "expectedPricePerKg", 90000,
                        "preparationStatus", "PLANNED"))))));
        assertThat(policy.validateTyped(singlePrompt, validSingle, contextFor(singlePrompt))
                .toolName()).isEqualTo("sale_plan.create");

        String multiPrompt = "Lập kế hoạch xuất bán Đợt M ngày 2026-11-20 cho bò SC-26001 nặng 450 kg giá 85000 đ/kg và bò SC-26002 nặng 380 kg giá 82k/kg";
        var crossAnimalSwapped = new ProposeTyped("sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                "name", "Đợt M",
                "expectedSaleDate", "2026-11-20",
                "items", List.of(
                        Map.of("cattleId", cow1Id.toString(), "expectedWeightKg", 380, "expectedPricePerKg", 82000, "preparationStatus", "PLANNED"),
                        Map.of("cattleId", cow2Id.toString(), "expectedWeightKg", 450, "expectedPricePerKg", 85000, "preparationStatus", "PLANNED"))))));
        clarification(multiPrompt, crossAnimalSwapped);

        var validMulti = new ProposeTyped("sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                "name", "Đợt M",
                "expectedSaleDate", "2026-11-20",
                "items", List.of(
                        Map.of("cattleId", cow1Id.toString(), "expectedWeightKg", 450, "expectedPricePerKg", 85000, "preparationStatus", "PLANNED"),
                        Map.of("cattleId", cow2Id.toString(), "expectedWeightKg", 380, "expectedPricePerKg", 82000, "preparationStatus", "PLANNED"))))));
        assertThat(policy.validateTyped(multiPrompt, validMulti, contextFor(multiPrompt))
                .toolName()).isEqualTo("sale_plan.create");

        String untaggedBareNumbers = "Lập kế hoạch xuất bán Đợt C ngày 2026-11-20 cho bò SC-26001 200 90000";
        clarification(untaggedBareNumbers, validSingle);
    }

    private void clarification(String prompt, ProposeTyped draft) {
        assertThatThrownBy(() -> policy.validateTyped(prompt, draft, contextFor(prompt)))
                .isInstanceOfSatisfying(AgentDraftSourcePolicy.Rejected.class,
                        rejected -> assertThat(rejected.kind()).isEqualTo(AgentDraftSourcePolicy.Kind.CLARIFICATION));
    }
}
