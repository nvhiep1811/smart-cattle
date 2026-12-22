package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BusinessToolOutputPolicyTest {
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final JsonMapper json = JsonMapper.builder().build();
    private final BusinessToolOutputPolicy policy = new BusinessToolOutputPolicy(json);
    private final BusinessToolCatalog catalog = new BusinessToolCatalog(json);

    @Test
    void policyRegistryMatchesMcpCatalogAndKeepsAssigneeLookupOwnerOnly() {
        List<Definition> mcpDefinitions = catalog.readDefinitions();
        Set<String> mcpCatalogNames = mcpDefinitions.stream().map(Definition::name).collect(Collectors.toSet());

        assertThat(ReadToolAccessPolicy.allToolNames()).hasSize(48);
        assertThat(ReadToolAccessPolicy.mcpToolNames()).isEqualTo(mcpCatalogNames);
        assertThat(ReadToolAccessPolicy.agentToolNames()).hasSize(47).contains("work.assignee.list")
                .doesNotContain("feed.type.list");
        assertThat(ReadToolAccessPolicy.isOwnerOnly("work.assignee.list")).isTrue();

        for (Definition definition : mcpDefinitions) {
            assertThat(ReadToolAccessPolicy.isOwnerOnly(definition.name()))
                    .as("ownerOnly parity for %s", definition.name())
                    .isEqualTo(definition.ownerOnly());
        }

        for (String tool : ReadToolAccessPolicy.allToolNames()) {
            var descriptor = ReadToolAccessPolicy.requireKnown(tool);
            assertThat(ToolQueryPolicy.supports(tool)).as("ToolQueryPolicy supports %s", tool).isTrue();
            assertThat(descriptor.projectionMode()).isEqualTo(ReadToolAccessPolicy.ProjectionMode.FIELD_WHITELIST);
            assertThat(descriptor.reviewedSchemaName()).isNotBlank();
        }
    }

    @Test
    void everyKnownReadToolAppliesWhitelistProjectionAndStripsSecrets() {
        for (String tool : ReadToolAccessPolicy.allToolNames()) {
            Object payload = samplePayloadWithSecrets(tool);
            Result projected = policy.project(new Result(tool, "ok", payload));
            String serialized = json.writeValueAsString(projected.data());
            assertThat(serialized)
                    .as("secret stripping for %s", tool)
                    .doesNotContain("PRIVATE_NOTE", "PRIVATE_SUPPLIER", "PRIVATE_REACTION",
                            "PRIVATE_CONTACT", "PRIVATE_USERNAME", "9999999", "secretField", "createdBy");
        }
    }

    @Test
    void unknownFutureToolFailsClosedInPolicyAndOutputProjection() {
        String futureTool = "unmapped.future_tool";
        assertThat(ReadToolAccessPolicy.isKnownReadTool(futureTool)).isFalse();
        assertThat(ReadToolAccessPolicy.isOwnerOnly(futureTool)).isTrue();
        assertThatThrownBy(() -> policy.project(new Result(futureTool, "ok", Map.of("id", ID.toString()))))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void targetedClarificationAllowsKnownReadToolsWithPartialArgsAndRejectsUnknownOrWriteTools() {
        var decoder = new GeminiIntentDecoder(new com.fasterxml.jackson.databind.ObjectMapper());
        String validClarification = """
                {
                  "kind": "CLARIFICATION",
                  "toolName": "finance.summary",
                  "arguments": {
                    "from": "2026-01-01",
                    "missingField": "DATE"
                  }
                }
                """;
        AgentIntent decoded = decoder.decodeContent(validClarification);
        assertThat(decoded.kind()).isEqualTo(ReplyKind.CLARIFICATION);
        assertThat(decoded.toolName()).isEqualTo("finance.summary");
        assertThat(decoded.from()).isEqualTo("2026-01-01");
        assertThat(decoded.missingField()).isEqualTo("DATE");

        String writeClarification = """
                {
                  "kind": "CLARIFICATION",
                  "toolName": "sale_plan.propose_create",
                  "arguments": {
                    "missingField": "DATE"
                  }
                }
                """;
        assertThatThrownBy(() -> decoder.decodeContent(writeClarification))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private Map<String, Object> samplePayloadWithSecrets(String tool) {
        return switch (tool) {
            case "cattle.get" -> cattleRow();
            case "cattle.list" -> page(List.of(cattleRow()));
            case "cattle.growth" -> page(List.of(growthRow()));
            case "cattle.history" -> page(List.of(
                    Map.of("id", ID, "type", "INTAKE", "occurredAt", "2026-01-01T00:00:00",
                            "secretField", "x",
                            "details", Map.of("entryDate", "2026-01-01", "initialWeightKg", 200,
                                    "purchasePrice", 9999999, "source", "PRIVATE_SUPPLIER")),
                    Map.of("id", OTHER_ID, "type", "MOVEMENT", "occurredAt", "2026-01-02T09:00:00",
                            "details", Map.of("fromBarnId", ID, "toBarnId", OTHER_ID,
                                    "movedAt", "2026-01-02T09:00:00", "secretField", "x")),
                    Map.of("id", ID, "type", "GROWTH", "occurredAt", "2026-01-03T09:00:00",
                            "details", Map.of("measuredAt", "2026-01-03T09:00:00", "weightKg", 210,
                                    "adgKgPerDay", 2.5, "note", "PRIVATE_NOTE"))));
            case "barn.get" -> barnRow();
            case "barn.list" -> page(List.of(barnRow()));
            case "production_batch.get" -> batchRow();
            case "production_batch.list" -> page(List.of(batchRow()));
            case "feeding.schedule.get" -> withSecrets(Map.of("id", ID, "barnId", ID, "productionBatchId", ID,
                    "feedTypeId", ID, "plannedQuantity", 10, "scheduledTime", "08:00:00",
                    "startDate", "2026-01-01", "frequency", "DAILY", "status", "PLANNED"));
            case "feeding.schedule.list" -> page(List.of(withSecrets(Map.of("id", ID, "barnId", ID,
                    "feedTypeId", ID, "plannedQuantity", 10, "scheduledTime", "08:00:00",
                    "startDate", "2026-01-01", "frequency", "DAILY", "status", "PLANNED"))));
            case "care.schedule.get" -> withSecrets(Map.of("id", ID, "cattleId", ID, "taskContent", "Check",
                    "scheduledAt", "2026-01-01T08:00:00", "priority", "NORMAL", "status", "PLANNED"));
            case "care.schedule.list" -> page(List.of(withSecrets(Map.of("id", ID, "cattleId", ID,
                    "taskContent", "Check", "scheduledAt", "2026-01-01T08:00:00", "priority", "NORMAL", "status", "PLANNED"))));
            case "vaccination.schedule.get" -> withSecrets(Map.of("id", ID, "targetScope", "CATTLE",
                    "vaccineName", "Vax", "preventedDisease", "FMD", "plannedDosage", "2ml",
                    "scheduledDate", "2026-01-10", "status", "PLANNED"));
            case "vaccination.schedule.list" -> page(List.of(withSecrets(Map.of("id", ID, "targetScope", "CATTLE",
                    "vaccineName", "Vax", "preventedDisease", "FMD", "plannedDosage", "2ml",
                    "scheduledDate", "2026-01-10", "status", "PLANNED"))));
            case "feeding.log.get" -> feedLogRow();
            case "feeding.log.list" -> page(List.of(feedLogRow()));
            case "care.record.get" -> careRecordRow();
            case "care.record.list" -> page(List.of(careRecordRow()));
            case "vaccination.record.get" -> vaccinationRecordRow();
            case "vaccination.record.list" -> page(List.of(vaccinationRecordRow()));
            case "work.get" -> workRow();
            case "work.list" -> page(List.of(workRow()));
            case "work.availability" -> page(List.of(withSecrets(Map.of("membershipId", ID, "state", "AVAILABLE",
                    "availabilityVerified", true, "busyTotal", 0, "busyTruncated", false,
                    "unknownTotal", 0, "unknownTruncated", false))));
            case "notifications.list" -> page(List.of(withSecrets(Map.of("id", ID, "type", "INFO", "title", "Alert",
                    "content", "Body", "priority", "NORMAL", "sentAt", "2026-01-01T00:00:00Z"))));
            case "expense.get" -> expenseRow();
            case "expense.list" -> page(List.of(expenseRow()));
            case "sale.plan.list" -> page(List.of(withSecrets(Map.of("id", ID, "name", "Q1",
                    "expectedSaleDate", "2026-03-01", "status", "DRAFT"))));
            case "sale.plan.get" -> withSecrets(Map.of("id", ID, "name", "Q1", "expectedSaleDate", "2026-03-01",
                    "status", "DRAFT", "estimate", Map.of("currency", "VND", "cattleCount", 2,
                            "totalExpectedWeightKg", 600, "totalExpectedRevenue", 30000000, "secretField", "x")));
            case "health.record.get" -> healthRow();
            case "health.record.list" -> page(List.of(healthRow()));
            case "diagnosis.history" -> page(List.of(withSecrets(Map.ofEntries(
                    Map.entry("id", ID),
                    Map.entry("cattleId", ID),
                    Map.entry("analyzedAt", "2026-01-01T10:00:00Z"),
                    Map.entry("predictedLabel", "HEALTHY"),
                    Map.entry("confidence", 0.91),
                    Map.entry("modelVersion", "v1"),
                    Map.entry("isHealthy", true),
                    Map.entry("disclaimer", "Preliminary"),
                    Map.entry("preliminary", true),
                    Map.entry("assessmentStatus", "CLEAR"),
                    Map.entry("warningCodes", List.of("NONE")),
                    Map.entry("policyVersion", "p1")))));
            case "sale.transaction.get" -> saleTransactionRow();
            case "sale.transaction.list" -> page(List.of(saleTransactionRow()));
            case "finance.summary" -> withSecrets(Map.of("from", "2026-01-01", "to", "2026-02-01",
                    "currency", "VND", "transactionCount", 1, "cattleSoldCount", 1,
                    "revenue", 1000, "expenses", 400, "periodDifference", 600, "interpretation", "POSITIVE"));
            case "fcr.summary" -> {
                Map<String, Object> fcr = new LinkedHashMap<>();
                fcr.put("fcr", null);
                fcr.put("totalFeedKg", null);
                fcr.put("totalGainKg", null);
                fcr.put("reasons", List.of("MISSING_GROWTH_BASELINE"));
                fcr.put("secretField", "x");
                yield fcr;
            }
            case "herd.report" -> withSecrets(Map.ofEntries(
                    Map.entry("generatedAt", "2026-01-01T00:00:00Z"),
                    Map.entry("totalCattleCount", 10),
                    Map.entry("activeCattleCount", 8),
                    Map.entry("soldCattleCount", 1),
                    Map.entry("exitedCattleCount", 1),
                    Map.entry("byBarn", List.of(Map.of("id", ID, "name", "Barn 1", "unassigned", false, "cattleCount", 8, "secretField", "x"))),
                    Map.entry("byBarnGroupCount", 1),
                    Map.entry("byBarnTruncated", false),
                    Map.entry("byProductionBatch", List.of(Map.of("id", OTHER_ID, "name", "Batch 1", "unassigned", false, "cattleCount", 8, "secretField", "x"))),
                    Map.entry("byProductionBatchGroupCount", 1),
                    Map.entry("byProductionBatchTruncated", false)));
            case "feeding.report" -> withSecrets(Map.of("from", "2026-01-01", "to", "2026-02-01",
                    "activeLogCount", 1, "totalCost", 50000,
                    "byFeedType", List.of(Map.of("feedTypeId", ID, "currentName", "Hay", "unit", "kg",
                            "totalQuantity", 10, "knownQuantityKg", 10, "convertedLogCount", 1,
                            "unconvertedLogCount", 0, "totalCost", 50000, "secretField", "x")),
                    "byFeedTypeGroupCount", 1, "byFeedTypeTruncated", false,
                    "logs", page(List.of(withSecrets(Map.of("id", ID, "feedTypeId", ID, "unit", "kg",
                            "fedAt", "2026-01-02T08:00:00", "quantity", 10, "quantityKg", 10, "costAmount", 50000))))));
            case "health.report" -> withSecrets(Map.of("from", "2026-01-01", "to", "2026-02-01",
                    "observationCount", 1,
                    "bySeverity", List.of(Map.of("severity", "MILD", "count", 1, "secretField", "x")),
                    "treatmentCount", 0, "vaccinationCount", 1,
                    "observations", page(List.of(withSecrets(Map.of("id", ID, "cattleId", ID,
                            "observedAt", "2026-01-02T08:00:00", "symptoms", "Mild cough",
                            "temperature", 38.5, "severity", "MILD", "followUp", "Monitor"))))));
            case "growth.report" -> withSecrets(Map.of("from", "2026-01-01", "to", "2026-02-01",
                    "measurements", page(List.of(growthRow()))));
            case "stock.get" -> stockItemRow();
            case "stock.list" -> page(List.of(stockItemRow()));
            case "stock.ledger" -> page(List.of(stockLedgerRow()));
            case "feed.type.list" -> page(List.of(withSecrets(Map.of("id", ID, "name", "Hay", "unit", "kg",
                    "referencePrice", 9999999))));
            case "work.assignee.list" -> page(List.of(withSecrets(Map.of("membershipId", ID, "displayName", "Mai",
                    "username", "PRIVATE_USERNAME", "email", "PRIVATE_CONTACT", "phone", "PRIVATE_CONTACT"))));
            case "health.case.list" -> page(List.of(withSecrets(Map.of("id", ID, "cattleCode", "SC-1", "status", "TREATING",
                    "severity", "MILD", "isolated", true, "openedAt", "2026-01-01T08:00"))));
            case "review.queue" -> page(List.of(withSecrets(Map.of("id", ID, "title", "Cho ăn sáng", "assigneeName", "Mai",
                    "handedInAt", "2026-01-01T08:00", "suspect", false))));
            case "field.request.list" -> page(List.of(withSecrets(Map.of("id", ID, "type", "ISOLATION", "status", "PENDING",
                    "urgency", "URGENT", "cattleCodes", "SC-1"))));
            case "fattening.summary" -> withSecrets(Map.of(
                    "batchId", ID, "batchName", "Batch A", "batchStatus", "ACTIVE",
                    "from", "2026-01-01T00:00:00", "to", "2026-02-01T00:00:00",
                    "herd", withSecrets(Map.of("currentActiveHeadcount", 5, "windowMemberCount", 5,
                            "soldInWindowCount", 0, "denominatorRule", "CURRENT_ACTIVE")),
                    "fcr", withSecrets(Map.of("fcr", 2.1, "totalFeedKg", 210, "totalGainKg", 100,
                            "reasons", List.of())),
                    "feeding", withSecrets(Map.of("activeLogCount", 2, "convertedLogCount", 2,
                            "unconvertedLogCount", 0, "knownQuantityKg", 210, "recordedFeedCost", 500000)),
                    "health", withSecrets(Map.of("observationCount", 1, "severeObservationCount", 0,
                            "treatmentCount", 1, "recordedTreatmentCost", 100000, "unknownPriceTreatmentCount", 0,
                            "experimentalHealthIndexExcluded", true, "experimentalHealthPolicyVersion", "v1",
                            "experimentalHealthLimitation", "EXCLUDED")),
                    "financial", withSecrets(Map.ofEntries(
                            Map.entry("currency", "VND"),
                            Map.entry("financialFromDate", "2026-01-01"),
                            Map.entry("financialToDate", "2026-02-01"),
                            Map.entry("revenue", 0),
                            Map.entry("directExpenses", 100000),
                            Map.entry("attributedCattleExpenses", 500000),
                            Map.entry("identifiedExpenses", 600000),
                            Map.entry("periodDifference", -600000),
                            Map.entry("unresolvedExpenseGroups", 0),
                            Map.entry("unresolvedSaleGroups", 0),
                            Map.entry("interpretation", "NEGATIVE"),
                            Map.entry("allocationPolicy", "DIRECT")))));
            default -> throw new IllegalStateException("Missing sample fixture for tool: " + tool);
        };
    }

    private Map<String, Object> cattleRow() {
        return withSecrets(Map.ofEntries(
                Map.entry("id", ID),
                Map.entry("code", "C-001"),
                Map.entry("breed", "Brahman"),
                Map.entry("sex", "FEMALE"),
                Map.entry("birthDate", "2024-01-01"),
                Map.entry("status", "ACTIVE"),
                Map.entry("entryDate", "2026-01-01"),
                Map.entry("initialWeightKg", 200),
                Map.entry("initialHealthStatus", "HEALTHY"),
                Map.entry("purchasePrice", 9999999),
                Map.entry("source", "PRIVATE_SUPPLIER")));
    }

    private Map<String, Object> growthRow() {
        return withSecrets(Map.of("id", ID, "cattleId", ID, "measuredAt", "2026-01-10T08:00:00",
                "weightKg", 220, "adgKgPerDay", 1.5));
    }

    private Map<String, Object> barnRow() {
        return withSecrets(Map.of("id", ID, "name", "Barn A", "capacity", 20, "status", "ACTIVE",
                "occupancy", 5, "description", "PRIVATE_NOTE"));
    }

    private Map<String, Object> batchRow() {
        return withSecrets(Map.of("id", ID, "name", "Batch A", "startDate", "2026-01-01",
                "expectedEndDate", "2026-06-01", "status", "ACTIVE"));
    }

    private Map<String, Object> feedLogRow() {
        return withSecrets(Map.of("id", ID, "barnId", ID, "feedTypeId", ID, "fedAt", "2026-01-02T08:00:00",
                "quantity", 15, "unit", "kg", "status", "ACTIVE"));
    }

    private Map<String, Object> careRecordRow() {
        return withSecrets(Map.of("id", ID, "cattleId", ID, "performedAt", "2026-01-02T08:00:00",
                "content", "Cleaned", "result", "Done", "recordStatus", "ACTIVE",
                "recordVersion", 1, "updatedAt", "2026-01-02T08:00:00Z"));
    }

    private Map<String, Object> vaccinationRecordRow() {
        return withSecrets(Map.of("id", ID, "cattleId", ID, "vaccineName", "FMD", "dosage", "2ml",
                "vaccinatedAt", "2026-01-02T08:00:00", "reaction", "PRIVATE_REACTION",
                "recordStatus", "ACTIVE", "recordVersion", 1, "updatedAt", "2026-01-02T08:00:00Z"));
    }

    private Map<String, Object> workRow() {
        return withSecrets(Map.of("id", ID, "title", "Feed", "description", "Morning feed",
                "scheduledAt", "2026-01-02T08:00:00", "dueAt", "2026-01-02T09:00:00",
                "sourceType", "FEEDING", "status", "PLANNED", "progressPercent", 0));
    }

    private Map<String, Object> expenseRow() {
        return withSecrets(Map.of("id", ID, "category", "FEED", "amount", 50000,
                "incurredDate", "2026-01-02", "description", "Hay purchase", "status", "ACTIVE"));
    }

    private Map<String, Object> healthRow() {
        return withSecrets(Map.of("id", ID, "recordStatus", "ACTIVE", "recordVersion", 1,
                "updatedAt", "2026-01-02T08:00:00Z", "cattleId", ID,
                "observedAt", "2026-01-02T08:00:00", "symptoms", "None", "severity", "MILD"));
    }

    private Map<String, Object> saleTransactionRow() {
        return withSecrets(Map.of("id", ID, "soldAt", "2026-01-15T10:00:00",
                "cattleCount", 2, "totalWeightKg", 600, "totalAmount", 30000000));
    }

    private Map<String, Object> stockItemRow() {
        return withSecrets(Map.ofEntries(
                Map.entry("id", ID),
                Map.entry("farmId", OTHER_ID),
                Map.entry("itemKind", "FEED"),
                Map.entry("itemId", ID),
                Map.entry("itemName", "Corn Silage"),
                Map.entry("catalogStatus", "ACTIVE"),
                Map.entry("unit", "kg"),
                Map.entry("onHandQuantity", 12),
                Map.entry("lowStockThreshold", 5),
                Map.entry("lowStock", false),
                Map.entry("version", 1),
                Map.entry("updatedAt", "2026-01-02T08:00:00Z")));
    }

    private Map<String, Object> stockLedgerRow() {
        return withSecrets(Map.ofEntries(
                Map.entry("id", ID),
                Map.entry("stockItemId", OTHER_ID),
                Map.entry("itemKind", "FEED"),
                Map.entry("itemId", ID),
                Map.entry("movementType", "RECEIPT"),
                Map.entry("quantityDelta", 10),
                Map.entry("balanceAfter", 12),
                Map.entry("unit", "kg"),
                Map.entry("reason", "Delivery"),
                Map.entry("sourceType", "MANUAL"),
                Map.entry("sourceId", ID),
                Map.entry("createdAt", "2026-01-02T08:00:00Z")));
    }

    private Map<String, Object> page(List<Map<String, Object>> items) {
        return withSecrets(Map.of("items", items, "page", Map.of("page", 0, "size", 10,
                "totalElements", items.size(), "totalPages", 1, "secretField", "x")));
    }

    private Map<String, Object> withSecrets(Map<String, Object> base) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        copy.put("note", "PRIVATE_NOTE");
        copy.put("secretField", "SECRET");
        copy.put("createdBy", ID);
        return copy;
    }
}
