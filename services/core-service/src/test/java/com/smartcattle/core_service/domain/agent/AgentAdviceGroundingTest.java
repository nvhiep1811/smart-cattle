package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.Fact;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentAdviceGroundingTest {
    private final AgentAdviceGrounding projection = new AgentAdviceGrounding();
    private final UUID farm = UUID.randomUUID();

    @Test void voidedClinicalActualsCannotGroundCurrentAdvice() {
        for (String tool : List.of("health.record.get", "care.record.get", "vaccination.record.get")) {
            UUID id = UUID.randomUUID();
            Map<String,Object> row = Map.of("id", id, "recordStatus", "VOIDED", "temperature", 40,
                    "severity", "SEVERE", "performedAt", "2026-10-20T10:00:00", "vaccinatedAt", "2026-10-20T10:00:00");
            var context = projection.project(farm, intent(tool, id),
                    new BusinessReadOperations.Result(tool, "Historical actual", row), Instant.EPOCH);
            assertThat(context.contextStatus()).as(tool).isEqualTo(ContextStatus.NO_DATA);
            assertThat(context.facts()).as(tool).isEmpty();
            assertThat(context.sources()).as(tool).isEmpty();
            assertThat(context.limitations()).contains("NO_RECORDED_DATA");
        }
    }

    @Test
    void operationalFcrGroundingRetainsEvidenceReasonsAlongsideNullRatio() {
        UUID batch = UUID.randomUUID();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("fcr", null); row.put("totalFeedKg", null); row.put("totalGainKg", null);
        row.put("reasons", List.of("MISSING_BOUNDARY_WEIGHT", "FEED_NOT_CONFIRMED"));
        var context = projection.project(farm, intent("fcr.summary", batch),
                new BusinessReadOperations.Result("fcr.summary", "retrieved", row), Instant.EPOCH);
        assertThat(context.facts()).anyMatch(f -> f.field().equals("fcr") && f.value() == null)
                .anyMatch(f -> f.field().equals("reason") && "MISSING_BOUNDARY_WEIGHT".equals(f.value()))
                .anyMatch(f -> f.field().equals("reason") && "FEED_NOT_CONFIRMED".equals(f.value()));
        row.put("reasons", List.of("PRIVATE_FAKE_REASON"));
        assertThatThrownBy(() -> projection.project(farm, intent("fcr.summary", batch),
                new BusinessReadOperations.Result("fcr.summary", "retrieved", row), Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void historyGroundsOnlyTypedOperationalFactsWithoutBusinessTextOrIdentifiers() {
        UUID cattle = UUID.randomUUID(), record = UUID.randomUUID();
        var result = new BusinessReadOperations.Result("cattle.history", "retrieved", PageResponse.of(List.of(
                Map.of("id", record, "type", "INTAKE", "occurredAt", "2026-01-01T00:00:00",
                        "details", Map.of("entryDate", "2026-01-01", "initialWeightKg", 200,
                                "purchasePrice", 12345, "initialHealthStatus", "PRIVATE_HEALTH", "source", "PRIVATE_SOURCE")),
                Map.of("id", UUID.randomUUID(), "type", "GROWTH", "occurredAt", "2026-02-01T00:00:00",
                        "details", Map.of("weightKg", 220, "note", "PRIVATE_NOTE"))), 0, 10, 12));
        var context = projection.project(farm, intent("cattle.history", cattle), result, Instant.EPOCH);
        assertThat(context.truncated()).isTrue();
        assertThat(context.facts()).anyMatch(f -> f.field().equals("initialWeightKg") && f.value().equals(200))
                .anyMatch(f -> f.field().equals("weightKg") && f.value().equals(220));
        assertThat(context.sources()).containsExactly(new SourceRef("CATTLE", cattle));
        assertThat(JsonMapper.builder().build().writeValueAsString(projection.providerFacts(context)))
                .doesNotContain("PRIVATE_", "12345", record.toString(), cattle.toString(), "purchasePrice");
    }

    @Test
    void availabilityGroundingKeepsUnverifiedAndNullWithoutIdentifyingStaff() {
        Map<String, Object> row = new LinkedHashMap<>(Map.of("membershipId", UUID.randomUUID(),
                "fullName", "PRIVATE_NAME", "state", "UNVERIFIED", "availabilityVerified", false,
                "busyTotal", 0, "busyTruncated", false, "unknownTotal", 53, "unknownTruncated", true));
        row.put("nextFreeStart", null);
        row.put("unknownSources", List.of(Map.of("id", UUID.randomUUID(), "name", "PRIVATE_TASK")));
        var result = new BusinessReadOperations.Result("work.availability", "snapshot", PageResponse.of(List.of(row), 0, 10, 13));
        var context = projection.project(farm, intent("work.availability", null), result, Instant.EPOCH);
        assertThat(context.facts()).anyMatch(f -> f.field().equals("state") && f.value().equals("UNVERIFIED"))
                .anyMatch(f -> f.field().equals("availabilityVerified") && Boolean.FALSE.equals(f.value()))
                .anyMatch(f -> f.field().equals("nextFreeStart") && f.value() == null)
                .anyMatch(f -> f.field().equals("unknownTotal") && f.value().equals(53));
        assertThat(context.sources()).containsExactly(new SourceRef("FARM", farm));
        assertThat(context.truncated()).isTrue();
        assertThat(JsonMapper.builder().build().writeValueAsString(projection.providerFacts(context)))
                .doesNotContain("PRIVATE_", farm.toString(), row.get("membershipId").toString(), "unknownSources");
    }

    @Test
    void everyReadToolHasAnExplicitPrivateFieldFreeProjection() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("barn", "capacity"); fields.put("production_batch", "status");
        fields.put("feeding.schedule", "plannedQuantity"); fields.put("care.schedule", "priority");
        fields.put("vaccination.schedule", "scheduledDate"); fields.put("feeding.log", "quantity");
        fields.put("care.record", "performedAt"); fields.put("vaccination.record", "vaccinatedAt");
        fields.put("work", "progressPercent"); fields.put("expense", "amount");
        fields.put("sale.plan", "expectedSaleDate"); fields.put("health.record", "temperature");
        fields.put("sale.transaction", "totalAmount");
        for (var entry : fields.entrySet()) {
            for (String suffix : List.of(".list", ".get")) {
                UUID id = UUID.randomUUID();
                String tool = entry.getKey() + suffix;
                Map<String, Object> row = new LinkedHashMap<>(Map.of("id", id,
                        entry.getValue(), entry.getValue().endsWith("At") || entry.getValue().endsWith("Date")
                                ? Instant.EPOCH : entry.getValue().equals("status") || entry.getValue().equals("priority") ? "ACTIVE" : 12,
                        "name", "PRIVATE_NAME", "description", "PRIVATE_DESCRIPTION", "farmId", farm,
                        "note", "PRIVATE_NOTE", "email", "private@example.test"));
                Object data = suffix.equals(".list") ? PageResponse.of(List.of(row), 0, 10, 1) : row;
                var result = new BusinessReadOperations.Result(tool, "retrieved", data, List.of(new SourceRef("FIXTURE", id)));
                var grounding = projection.project(farm, intent(tool, suffix.equals(".get") ? id : null), result, Instant.EPOCH);
                assertThat(grounding.contextStatus()).as(tool).isEqualTo(ContextStatus.RECORDED);
                assertThat(grounding.facts()).as(tool).anyMatch(f -> f.field().equals(entry.getValue()));
                String submitted = JsonMapper.builder().build().writeValueAsString(projection.providerFacts(grounding));
                assertThat(submitted).doesNotContain("PRIVATE_", farm.toString(), id.toString(), "private@example.test", "source");
            }
        }
        for (var entry : Map.of("finance.summary", "revenue", "fcr.summary", "totalFeedKg", "herd.report", "activeCattleCount",
                "health.report", "observationCount", "feeding.report", "activeLogCount").entrySet()) {
            var result = new BusinessReadOperations.Result(entry.getKey(), "retrieved", Map.of(entry.getValue(), 12));
            var grounding = projection.project(farm, intent(entry.getKey(), entry.getKey().equals("fcr.summary") ? UUID.randomUUID() : null), result, Instant.EPOCH);
            assertThat(grounding.facts()).as(entry.getKey()).anyMatch(f -> f.field().equals(entry.getValue()));
            assertThat(grounding.sources()).isNotEmpty();
        }
    }

    @Test
    void vietnameseGroundingCapsBytesFactsAndSourcesTogether() {
        List<Map<String, Object>> rows = IntStream.range(0, 11).mapToObj(i -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", UUID.randomUUID()); row.put("capacity", i); row.put("occupancy", i);
            row.put("status", "ACTIVE"); row.put("name", "Trại bò " + "ế".repeat(150));
            return row;
        }).toList();
        var result = new BusinessReadOperations.Result("barn.list", "retrieved", PageResponse.of(rows, 0, 10, 11));
        var grounding = projection.project(farm, intent("barn.list", null), result, Instant.EPOCH);
        assertThat(grounding.facts()).isNotEmpty().hasSizeLessThanOrEqualTo(30);
        assertThat(grounding.sources()).hasSizeLessThanOrEqualTo(10);
        assertThat(grounding.truncated()).isTrue();
        assertThat(grounding.limitations()).contains("DATA_TRUNCATED", "REFERENCE_ONLY");
        assertThat(JsonMapper.builder().build().writeValueAsBytes(projection.providerFacts(grounding))).hasSizeLessThanOrEqualTo(12288);
        assertThat(grounding.facts()).allMatch(f -> f.source() == null || grounding.sources().contains(f.source()));
    }

    @Test
    void scalarFactsRejectNonFiniteAndPrivateShapes() {
        for (Object bad : List.of(Double.NaN, Double.POSITIVE_INFINITY, Map.of("token", "secret"), List.of("value"), "x".repeat(161))) {
            assertThatThrownBy(() -> new Fact("F1", "capacity", "Capacity", bad, null, null)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void freeTextExpenseCategoryAndFeedUnitNeverReachProvider() {
        UUID id = UUID.randomUUID();
        for (var entry : Map.of("expense.get", Map.of("id", id, "amount", 12, "category", "PRIVATE_BUSINESS_TEXT"),
                "feeding.log.get", Map.of("id", id, "quantity", 12, "unit", "PRIVATE_BUSINESS_TEXT")).entrySet()) {
            var result = new BusinessReadOperations.Result(entry.getKey(), "retrieved", entry.getValue());
            var context = projection.project(farm, intent(entry.getKey(), id), result, Instant.EPOCH);
            assertThat(JsonMapper.builder().build().writeValueAsString(projection.providerFacts(context))).doesNotContain("PRIVATE_BUSINESS_TEXT");
        }
    }

    @Test
    void emptyListIsNoDataWithoutInventedSources() {
        var result = new BusinessReadOperations.Result("barn.list", "empty", PageResponse.of(List.of(), 0, 10, 0));
        var context = projection.project(farm, intent("barn.list", null), result, Instant.EPOCH);
        assertThat(context.contextStatus()).isEqualTo(ContextStatus.NO_DATA);
        assertThat(context.groundedAt()).isEqualTo(Instant.EPOCH);
        assertThat(context.sources()).isEmpty(); assertThat(context.facts()).isEmpty();
    }

    @Test
    void remainingTypedAndReportToolsRetainSourcesAndAssessmentWithoutPrivateText() {
        UUID cattle = UUID.randomUUID(), record = UUID.randomUUID();
        CattleResponse cow = new CattleResponse(cattle, farm, "PRIVATE_CODE", "PRIVATE_BREED", Sex.FEMALE,
                LocalDate.of(2020, 1, 1), 72, Status.ACTIVE, null, null, "PRIVATE_NOTE", "PRIVATE_SOURCE",
                LocalDate.of(2025, 1, 1), BigDecimal.TEN, BigDecimal.valueOf(200), "PRIVATE_HEALTH", Instant.EPOCH, Instant.EPOCH, null);
        GrowthResponse growth = new GrowthResponse(record, cattle, LocalDateTime.of(2026, 1, 1, 8, 0),
                BigDecimal.valueOf(220), BigDecimal.ONE, "PRIVATE_NOTE", Instant.EPOCH);
        Map<String, Object> diagnosis = new LinkedHashMap<>(Map.of("id", record, "predictedLabel", "HEALTHY",
                "confidence", 99, "isHealthy", true, "assessmentStatus", "NEEDS_REVIEW", "preliminary", true,
                "warningCodes", List.of("LOW_CONFIDENCE"), "policyVersion", "policy-v1", "note", "PRIVATE_NOTE"));
        for (String tool : List.of("cattle.get", "cattle.list", "cattle.growth", "notifications.list", "diagnosis.history", "growth.report")) {
            Object data = switch (tool) {
                case "cattle.get" -> cow;
                case "cattle.list" -> PageResponse.of(List.of(cow), 0, 10, 1);
                case "cattle.growth" -> PageResponse.of(List.of(growth), 0, 10, 1);
                case "notifications.list" -> PageResponse.of(List.of(Map.of("id", record, "type", "WORK_ASSIGNED", "body", "PRIVATE_BODY")), 0, 10, 1);
                case "diagnosis.history" -> PageResponse.of(List.of(diagnosis), 0, 10, 1);
                default -> Map.of("measurements", PageResponse.of(List.of(Map.of("id", record, "weightKg", 220, "note", "PRIVATE_NOTE")), 0, 10, 1));
            };
            var grounding = projection.project(farm, intent(tool, cattle), new BusinessReadOperations.Result(tool, "retrieved", data), Instant.EPOCH);
            assertThat(grounding.facts()).as(tool).isNotEmpty();
            assertThat(grounding.sources()).as(tool).isNotEmpty();
            assertThat(JsonMapper.builder().build().writeValueAsString(projection.providerFacts(grounding)))
                    .as(tool).doesNotContain("PRIVATE_", cattle.toString(), record.toString());
            if (tool.equals("diagnosis.history")) {
                assertThat(grounding.limitations()).contains("VISION_NEEDS_REVIEW", "CONFIDENCE_NOT_CLINICAL", "VISION_PRELIMINARY");
                assertThat(grounding.facts()).anyMatch(f -> f.field().equals("warningCode") && f.value().equals("LOW_CONFIDENCE"));
            }
        }
    }

    private AgentIntent intent(String tool, UUID id) {
        return new AgentIntent(ReplyKind.READ, tool, id == null ? null : id.toString(), null, null, null, null, null);
    }
}
