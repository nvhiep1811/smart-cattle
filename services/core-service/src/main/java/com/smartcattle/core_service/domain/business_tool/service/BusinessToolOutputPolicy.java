package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;
import java.util.Set;

/** Explicit field-whitelist output minimization and bounded payload enforcement across all read tools. */
@Component
public final class BusinessToolOutputPolicy implements BusinessReadProjection {
    private static final int MAX_ITEMS = 10;
    private static final int MAX_STRING_LIST = 50;
    private static final int MAX_PAYLOAD_BYTES = 65536;

    private static final Set<String> PAGE_META = Set.of("page", "size", "totalElements", "totalPages");

    private static final Set<String> CATTLE = Set.of("id", "code", "breed", "sex", "birthDate", "estimatedAgeMonths",
            "status", "barnId", "productionBatchId", "entryDate", "initialWeightKg", "initialHealthStatus");
    private static final Set<String> GROWTH = Set.of("id", "cattleId", "measuredAt", "weightKg", "adgKgPerDay");
    private static final Set<String> CATTLE_HISTORY_ITEM = Set.of("id", "type", "occurredAt");
    private static final Set<String> HISTORY_INTAKE = Set.of("entryDate", "initialWeightKg");
    private static final Set<String> HISTORY_MOVEMENT = Set.of("fromBarnId", "toBarnId", "movedAt");
    private static final Set<String> HISTORY_GROWTH = Set.of("measuredAt", "weightKg", "adgKgPerDay");

    private static final Set<String> BARN = Set.of("id", "name", "capacity", "status", "occupancy");
    private static final Set<String> BATCH = Set.of("id", "name", "startDate", "expectedEndDate", "status");

    private static final Set<String> FEEDING_SCHEDULE = Set.of("id", "sourceKind", "barnId", "productionBatchId", "feedTypeId",
            "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "assignedMembershipId", "status",
            // A lot's care calendar (Lịch lô): the plan item's work and when (OperationsReadTools.planItems).
            "title", "scheduledAt", "durationMinutes");
    private static final Set<String> CARE_SCHEDULE = Set.of("id", "sourceKind", "barnId", "cattleId", "taskContent",
            "scheduledAt", "priority", "assignedMembershipId", "status", "productionBatchId", "plannedQuantity",
            "durationMinutes");
    private static final Set<String> HEALTH_CASE = Set.of("id", "cattleCode", "status", "severity", "diagnosis", "barnName",
            "isolated", "contagious", "planName", "lastTemperature", "openedAt");
    private static final Set<String> REVIEW_ITEM = Set.of("id", "title", "assigneeName", "taskType", "handedInAt", "suspect");
    private static final Set<String> FIELD_REQUEST = Set.of("id", "type", "urgency", "status", "reason", "requesterName",
            "cattleCodes", "toBarnName", "supplyName");
    private static final Set<String> VACCINATION_SCHEDULE = Set.of("id", "targetScope", "barnId", "vaccineName",
            "preventedDisease", "plannedDosage", "scheduledDate", "scheduledTime", "durationMinutes",
            "assignedMembershipId", "status");
    private static final Set<String> FEED_LOG = Set.of("id", "barnId", "productionBatchId", "feedTypeId",
            "scheduleId", "fedAt", "quantity", "unit", "status");
    private static final Set<String> STOCK_ITEM = Set.of("id", "sourceKind", "itemKind", "itemId", "itemName", "catalogStatus",
            "unit", "onHandQuantity", "lowStockThreshold", "lowStock", "version", "updatedAt", "unitPrice", "toBuy");
    /** Field workers see inventory quantities and thresholds, never unit purchase prices. */
    private static final Set<String> STOCK_ITEM_WORKER = Set.of("id", "itemKind", "itemId", "itemName", "catalogStatus",
            "unit", "onHandQuantity", "lowStockThreshold", "lowStock", "version", "updatedAt", "toBuy");
    private static final Set<String> STOCK_LEDGER_ENTRY = Set.of("id", "stockItemId", "itemKind", "itemId",
            "movementType", "quantityDelta", "balanceAfter", "unit", "reason", "sourceType", "sourceId", "createdAt");

    private static final Set<String> CARE_RECORD = Set.of("id", "barnId", "cattleId", "scheduleId", "performedAt",
            "content", "result", "recordStatus", "recordVersion", "updatedAt");
    private static final Set<String> VACCINATION_RECORD = Set.of("id", "cattleId", "scheduleId", "vaccineName",
            "dosage", "vaccinatedAt", "recordStatus", "recordVersion", "updatedAt");
    private static final Set<String> WORK_TASK = Set.of("id", "title", "description", "scheduledAt", "dueAt",
            "assignedMembershipId", "sourceType", "status", "progressPercent");
    private static final Set<String> WORK_AVAILABILITY = Set.of("membershipId", "state", "availabilityVerified",
            "busyTotal", "busyTruncated", "unknownTotal", "unknownTruncated", "nextFreeStart");
    private static final Set<String> NOTIFICATION = Set.of("id", "type", "title", "content", "priority",
            "sentAt", "readAt", "relatedResourceType", "relatedResourceId");

    private static final Set<String> EXPENSE = Set.of("id", "category", "amount", "incurredDate", "description", "status");
    private static final Set<String> SALE_PLAN_HEADER = Set.of("id", "name", "expectedSaleDate", "status");
    private static final Set<String> SALE_PLAN_ESTIMATE = Set.of("currency", "cattleCount",
            "totalExpectedWeightKg", "totalExpectedRevenue");
    private static final Set<String> HEALTH_RECORD = Set.of("id", "recordStatus", "recordVersion", "updatedAt",
            "cattleId", "observedAt", "symptoms", "temperature", "severity", "followUp");
    private static final Set<String> DIAGNOSIS_SCALARS = Set.of("id", "cattleId", "analyzedAt", "predictedLabel",
            "confidence", "modelVersion", "isHealthy", "disclaimer", "preliminary", "assessmentStatus", "policyVersion");
    private static final Set<String> SALE_TRANSACTION = Set.of("id", "soldAt", "cattleCount", "totalWeightKg", "totalAmount");
    private static final Set<String> FINANCE_SUMMARY = Set.of("from", "to", "currency", "transactionCount",
            "cattleSoldCount", "revenue", "expenses", "periodDifference", "interpretation");
    private static final Set<String> FCR_SCALARS = Set.of("fcr", "totalFeedKg", "totalGainKg");
    private static final Set<String> FATTENING_SCALARS = Set.of("batchId", "batchName", "batchStatus", "from", "to");
    /** What the FCR was read over (weigh rounds, joins and exits) and the feed money behind it, server-computed. */
    private static final Set<String> FATTENING_BASIS = Set.of("animals", "joined", "sold", "exited", "movedOut",
            "exitedWithoutWeighing", "missingWeightCount");
    private static final Set<String> FATTENING_COSTS = Set.of("feedCostPerKgFeed", "feedCostPerKgGain");
    private static final Set<String> FATTENING_HERD = Set.of("currentActiveHeadcount", "windowMemberCount",
            "soldInWindowCount", "denominatorRule");
    private static final Set<String> FATTENING_FEEDING = Set.of("activeLogCount", "convertedLogCount",
            "unconvertedLogCount", "knownQuantityKg", "recordedFeedCost");
    private static final Set<String> FATTENING_HEALTH = Set.of("observationCount", "severeObservationCount",
            "treatmentCount", "recordedTreatmentCost", "unknownPriceTreatmentCount",
            "experimentalHealthIndexExcluded", "experimentalHealthPolicyVersion", "experimentalHealthLimitation");
    private static final Set<String> FATTENING_FINANCIAL = Set.of("currency", "financialFromDate", "financialToDate",
            "revenue", "directExpenses", "attributedCattleExpenses", "identifiedExpenses", "periodDifference",
            "unresolvedExpenseGroups", "unresolvedSaleGroups", "interpretation", "allocationPolicy");

    private static final Set<String> HERD_REPORT_SCALARS = Set.of("generatedAt", "totalCattleCount",
            "activeCattleCount", "soldCattleCount", "exitedCattleCount", "byBarnGroupCount", "byBarnTruncated",
            "byProductionBatchGroupCount", "byProductionBatchTruncated");
    private static final Set<String> HERD_GROUP_COUNT = Set.of("id", "name", "unassigned", "cattleCount");

    private static final Set<String> FEEDING_REPORT_SCALARS = Set.of("from", "to", "activeLogCount", "totalCost",
            "byFeedTypeGroupCount", "byFeedTypeTruncated");
    private static final Set<String> FEEDING_REPORT_GROUP = Set.of("feedTypeId", "currentName", "unit",
            "totalQuantity", "knownQuantityKg", "convertedLogCount", "unconvertedLogCount", "totalCost");
    private static final Set<String> FEEDING_REPORT_LOG = Set.of("id", "feedTypeId", "unit", "fedAt",
            "quantity", "quantityKg", "costAmount");

    private static final Set<String> HEALTH_REPORT_SCALARS = Set.of("from", "to", "observationCount",
            "treatmentCount", "vaccinationCount");
    private static final Set<String> HEALTH_REPORT_SEVERITY = Set.of("severity", "count");
    private static final Set<String> HEALTH_REPORT_OBSERVATION = Set.of("id", "cattleId", "observedAt",
            "symptoms", "temperature", "severity", "followUp");

    private static final Set<String> GROWTH_REPORT_SCALARS = Set.of("from", "to");

    private static final Map<String, Set<String>> SINGLE_FIELDS = Map.ofEntries(
            Map.entry("cattle.get", CATTLE),
            Map.entry("barn.get", BARN),
            Map.entry("production_batch.get", BATCH),
            Map.entry("feeding.schedule.get", FEEDING_SCHEDULE),
            Map.entry("care.schedule.get", CARE_SCHEDULE),
            Map.entry("vaccination.schedule.get", VACCINATION_SCHEDULE),
            Map.entry("feeding.log.get", FEED_LOG),
            Map.entry("care.record.get", CARE_RECORD),
            Map.entry("vaccination.record.get", VACCINATION_RECORD),
            Map.entry("work.get", WORK_TASK),
            Map.entry("expense.get", EXPENSE),
            Map.entry("health.record.get", HEALTH_RECORD),
            Map.entry("sale.transaction.get", SALE_TRANSACTION),
            Map.entry("stock.get", STOCK_ITEM),
            Map.entry("finance.summary", FINANCE_SUMMARY));

    private static final Map<String, Set<String>> PAGED_FIELDS = Map.ofEntries(
            Map.entry("cattle.list", CATTLE),
            Map.entry("cattle.growth", GROWTH),
            Map.entry("barn.list", BARN),
            Map.entry("production_batch.list", BATCH),
            Map.entry("feeding.schedule.list", FEEDING_SCHEDULE),
            Map.entry("care.schedule.list", CARE_SCHEDULE),
            Map.entry("vaccination.schedule.list", VACCINATION_SCHEDULE),
            Map.entry("feeding.log.list", FEED_LOG),
            Map.entry("care.record.list", CARE_RECORD),
            Map.entry("vaccination.record.list", VACCINATION_RECORD),
            Map.entry("work.list", WORK_TASK),
            Map.entry("work.availability", WORK_AVAILABILITY),
            Map.entry("notifications.list", NOTIFICATION),
            Map.entry("expense.list", EXPENSE),
            Map.entry("sale.plan.list", SALE_PLAN_HEADER),
            Map.entry("health.record.list", HEALTH_RECORD),
            Map.entry("sale.transaction.list", SALE_TRANSACTION),
            Map.entry("stock.list", STOCK_ITEM),
            Map.entry("stock.ledger", STOCK_LEDGER_ENTRY),
            Map.entry("feed.type.list", Set.of("id", "name", "unit")),
            Map.entry("work.assignee.list", Set.of("membershipId", "displayName")),
            Map.entry("health.case.list", HEALTH_CASE),
            Map.entry("review.queue", REVIEW_ITEM),
            Map.entry("field.request.list", FIELD_REQUEST));

    private final JsonMapper json;

    public BusinessToolOutputPolicy(JsonMapper json) {
        this.json = json;
    }

    @Override
    public BusinessReadOperations.Result project(BusinessReadOperations.Result result) {
        return project(result, true);
    }

    @Override
    public BusinessReadOperations.Result project(BusinessReadOperations.Result result, boolean owner) {
        if (result == null || result.toolName() == null
                || !ReadToolAccessPolicy.isKnownReadTool(result.toolName())) {
            throw unavailable();
        }
        JsonNode data = json.valueToTree(result.data());
        JsonNode projected = projectToolData(result.toolName(), data, owner);
        if (json.writeValueAsBytes(projected).length > MAX_PAYLOAD_BYTES) {
            throw unavailable();
        }
        // Crosses both Jackson 3 HTTP and Jackson 2 receipt/history boundaries: expose plain values, not a mapper-specific tree.
        return new BusinessReadOperations.Result(result.toolName(), result.reply(),
                json.convertValue(projected, Object.class), result.sources());
    }

    private JsonNode projectToolData(String toolName, JsonNode data, boolean owner) {
        if (!owner && "stock.get".equals(toolName)) {
            return scalarFields(data, STOCK_ITEM_WORKER);
        }
        if (!owner && "stock.list".equals(toolName)) {
            return projectPage(data, row -> scalarFields(row, STOCK_ITEM_WORKER));
        }
        Set<String> singleAllowed = SINGLE_FIELDS.get(toolName);
        if (singleAllowed != null) {
            return scalarFields(data, singleAllowed);
        }
        Set<String> pagedAllowed = PAGED_FIELDS.get(toolName);
        if (pagedAllowed != null) {
            ObjectNode page = projectPage(data, row -> scalarFields(row, pagedAllowed));
            // Only owner Agent read snapshots carry this metadata. MCP and advice never add it.
            if (owner && "work.availability".equals(toolName) && data.has("windowFrom")) {
                page.setAll(scalarFields(data, Set.of("windowFrom", "windowTo", "viewerMembershipId")));
            }
            return page;
        }
        return switch (toolName) {
            case "cattle.history" -> projectPage(data, this::projectHistoryRow);
            case "diagnosis.history" -> projectPage(data, this::projectDiagnosisRow);
            case "sale.plan.get" -> projectSalePlanDetail(data);
            case "fcr.summary" -> projectFcrSummary(data);
            case "fattening.summary" -> projectFatteningSummary(data);
            case "herd.report" -> projectHerdReport(data);
            case "feeding.report" -> projectFeedingReport(data);
            case "health.report" -> projectHealthReport(data);
            case "growth.report" -> projectGrowthReport(data);
            default -> throw unavailable();
        };
    }

    private ObjectNode projectHistoryRow(JsonNode source) {
        ObjectNode projected = scalarFields(source, CATTLE_HISTORY_ITEM);
        String type = projected.path("type").asString("");
        JsonNode details = source.get("details");
        Set<String> allowedDetails = switch (type) {
            case "INTAKE" -> HISTORY_INTAKE;
            case "MOVEMENT" -> HISTORY_MOVEMENT;
            case "GROWTH" -> HISTORY_GROWTH;
            default -> throw unavailable();
        };
        projected.set("details", scalarFields(details, allowedDetails));
        return projected;
    }

    private ObjectNode projectDiagnosisRow(JsonNode source) {
        ObjectNode projected = scalarFields(source, DIAGNOSIS_SCALARS);
        copyStringArrayIfPresent(source, projected, "warningCodes");
        return projected;
    }

    private ObjectNode projectSalePlanDetail(JsonNode source) {
        ObjectNode projected = scalarFields(source, SALE_PLAN_HEADER);
        if (source.has("estimate")) {
            JsonNode estimate = source.get("estimate");
            projected.set("estimate", estimate.isNull() ? estimate : scalarFields(estimate, SALE_PLAN_ESTIMATE));
        }
        return projected;
    }

    private ObjectNode projectFcrSummary(JsonNode source) {
        ObjectNode projected = scalarFields(source, FCR_SCALARS);
        copyStringArrayIfPresent(source, projected, "reasons");
        return projected;
    }

    private ObjectNode projectFatteningSummary(JsonNode source) {
        ObjectNode projected = scalarFields(source, FATTENING_SCALARS);
        projected.set("herd", scalarFields(source.get("herd"), FATTENING_HERD));
        projected.set("fcr", projectFcrSummary(source.get("fcr")));
        projected.set("feeding", scalarFields(source.get("feeding"), FATTENING_FEEDING));
        projected.set("health", scalarFields(source.get("health"), FATTENING_HEALTH));
        projected.set("financial", scalarFields(source.get("financial"), FATTENING_FINANCIAL));
        // Added later: summaries stored before them (conversation history) have neither.
        if (source.has("fcrBasis")) projected.set("fcrBasis", scalarFields(source.get("fcrBasis"), FATTENING_BASIS));
        if (source.has("costs")) projected.set("costs", scalarFields(source.get("costs"), FATTENING_COSTS));
        return projected;
    }

    private ObjectNode projectHerdReport(JsonNode source) {
        ObjectNode projected = scalarFields(source, HERD_REPORT_SCALARS);
        projected.set("byBarn", projectObjectArray(source.get("byBarn"), HERD_GROUP_COUNT));
        projected.set("byProductionBatch", projectObjectArray(source.get("byProductionBatch"), HERD_GROUP_COUNT));
        return projected;
    }

    private ObjectNode projectFeedingReport(JsonNode source) {
        ObjectNode projected = scalarFields(source, FEEDING_REPORT_SCALARS);
        projected.set("byFeedType", projectObjectArray(source.get("byFeedType"), FEEDING_REPORT_GROUP));
        projected.set("logs", projectPage(source.get("logs"), row -> scalarFields(row, FEEDING_REPORT_LOG)));
        return projected;
    }

    private ObjectNode projectHealthReport(JsonNode source) {
        ObjectNode projected = scalarFields(source, HEALTH_REPORT_SCALARS);
        projected.set("bySeverity", projectObjectArray(source.get("bySeverity"), HEALTH_REPORT_SEVERITY));
        projected.set("observations", projectPage(source.get("observations"), row -> scalarFields(row, HEALTH_REPORT_OBSERVATION)));
        return projected;
    }

    private ObjectNode projectGrowthReport(JsonNode source) {
        ObjectNode projected = scalarFields(source, GROWTH_REPORT_SCALARS);
        projected.set("measurements", projectPage(source.get("measurements"), row -> scalarFields(row, GROWTH)));
        return projected;
    }

    @FunctionalInterface
    private interface RowProjector {
        ObjectNode project(JsonNode row);
    }

    private ObjectNode projectPage(JsonNode source, RowProjector rowProjector) {
        if (source == null || !source.isObject()
                || !source.path("items").isArray()
                || source.path("items").size() > MAX_ITEMS) {
            throw unavailable();
        }
        ArrayNode items = json.createArrayNode();
        for (JsonNode row : source.path("items")) {
            items.add(rowProjector.project(row));
        }
        ObjectNode pageNode = json.createObjectNode();
        pageNode.set("items", items);
        if (source.has("page")) {
            JsonNode meta = source.get("page");
            pageNode.set("page", meta.isNull() ? meta : scalarFields(meta, PAGE_META));
        }
        return pageNode;
    }

    private ArrayNode projectObjectArray(JsonNode source, Set<String> allowed) {
        if (source == null || !source.isArray() || source.size() > MAX_ITEMS) {
            throw unavailable();
        }
        ArrayNode array = json.createArrayNode();
        for (JsonNode item : source) {
            array.add(scalarFields(item, allowed));
        }
        return array;
    }

    private ObjectNode scalarFields(JsonNode source, Set<String> allowed) {
        if (source == null || !source.isObject()) {
            throw unavailable();
        }
        ObjectNode projected = json.createObjectNode();
        for (String name : allowed) {
            if (source.has(name)) {
                JsonNode value = source.get(name);
                if (value == null || !value.isValueNode()) {
                    throw unavailable();
                }
                projected.set(name, value);
            }
        }
        return projected;
    }

    private void copyStringArrayIfPresent(JsonNode source, ObjectNode target, String field) {
        if (!source.has(field)) {
            return;
        }
        JsonNode value = source.get(field);
        if (value == null || value.isNull()) {
            target.set(field, json.nullNode());
            return;
        }
        if (!value.isArray() || value.size() > MAX_STRING_LIST) {
            throw unavailable();
        }
        ArrayNode copied = json.createArrayNode();
        for (JsonNode element : value) {
            if (element == null || !element.isTextual()) {
                throw unavailable();
            }
            copied.add(element);
        }
        target.set(field, copied);
    }

    private static AppException unavailable() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Business tool result unavailable");
    }
}
