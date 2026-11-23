package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Explicit per-tool projection; business free text and identifiers never reach the model. */
@Component
public class AgentAdviceGrounding {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> BASE_LIMITATIONS = List.of("REFERENCE_ONLY", "USER_INPUT_UNVERIFIED");

    public Grounding project(UUID farmId, AgentIntent intent, BusinessReadOperations.Result result, Instant groundedAt) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ || result == null
                || intent.toolName() == null || !intent.toolName().equals(result.toolName()) || groundedAt == null) throw invalid();
        Builder b = new Builder(intent.toolName(), groundedAt);
        Object data = result.data();
        switch (intent.toolName()) {
            case "cattle.get", "cattle.list" -> {
                for (Object row : b.rows(data)) {
                    if (!(row instanceof CattleResponse c) || !farmId.equals(c.farmId())) throw invalid();
                    SourceRef source = new SourceRef("CATTLE", c.id());
                    b.add("sex", c.sex(), source); b.add("birthDate", c.birthDate(), source);
                    b.add("estimatedAgeMonths", c.estimatedAgeMonths(), source); b.add("status", c.status(), source);
                    b.add("entryDate", c.entryDate(), source); b.add("initialWeightKg", c.initialWeightKg(), source);
                }
            }
            case "cattle.growth" -> {
                for (Object row : b.rows(data)) {
                    if (!(row instanceof GrowthResponse g) || !g.cattleId().toString().equalsIgnoreCase(intent.resourceId())) throw invalid();
                    SourceRef source = new SourceRef("GROWTH_RECORD", g.id());
                    b.add("measuredAt", g.measuredAt(), source); b.add("weightKg", g.weightKg(), source); b.add("adgKgPerDay", g.adgKgPerDay(), source);
                }
            }
            case "cattle.history" -> {
                SourceRef source = new SourceRef("CATTLE", uuid(intent.resourceId()));
                for (Object item : b.rows(data)) {
                    Map<?, ?> row = map(item);
                    Map<?, ?> details = map(row.get("details"));
                    String type = String.valueOf(row.get("type"));
                    if (!Set.of("INTAKE", "MOVEMENT", "GROWTH").contains(type)) throw invalid();
                    b.add("historyType", type, source);
                    b.fields(row, source, "occurredAt");
                    switch (type) {
                        case "INTAKE" -> b.fields(details, source, "entryDate", "initialWeightKg");
                        case "MOVEMENT" -> b.fields(details, source, "movedAt");
                        case "GROWTH" -> b.fields(details, source, "measuredAt", "weightKg", "adgKgPerDay");
                        default -> throw invalid();
                    }
                }
            }
            case "work.availability" -> {
                SourceRef source = new SourceRef("FARM", farmId);
                b.add("from", intent.from(), source); b.add("to", intent.to(), source);
                for (Object item : b.rows(data)) {
                    Map<?, ?> row = map(item);
                    b.fields(row, source, "state", "availabilityVerified", "busyTotal", "busyTruncated",
                            "unknownTotal", "unknownTruncated", "nextFreeStart");
                    if (Boolean.TRUE.equals(row.get("busyTruncated")) || Boolean.TRUE.equals(row.get("unknownTruncated"))) b.truncated = true;
                }
            }
            case "barn.list", "barn.get" -> b.projectRows(data, "BARN", "capacity", "occupancy", "status");
            case "production_batch.list", "production_batch.get" -> b.projectRows(data, "PRODUCTION_BATCH", "startDate", "expectedEndDate", "status");
            case "feeding.schedule.list", "feeding.schedule.get" -> b.projectRows(data, "FEEDING_SCHEDULE", "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "status");
            case "care.schedule.list", "care.schedule.get" -> b.projectRows(data, "CARE_SCHEDULE", "scheduledAt", "priority", "status");
            case "vaccination.schedule.list", "vaccination.schedule.get" -> b.projectRows(data, "VACCINATION_SCHEDULE", "scheduledDate", "targetScope", "status");
            case "feeding.log.list", "feeding.log.get" -> b.projectRows(data, "FEEDING_LOG", "fedAt", "quantity", "unit", "status");
            case "care.record.list", "care.record.get" -> b.projectRows(data, "CARE_RECORD", "performedAt");
            case "vaccination.record.list", "vaccination.record.get" -> {
                // A row from accepted Tiêm phòng work is that task's dose row, not a vaccination record.
                for (Object item : b.rows(data)) {
                    Map<?, ?> row = map(item);
                    if ("VOIDED".equals(row.get("recordStatus"))) continue;
                    String type = "ACCEPTED_TASK".equals(row.get("recordStatus")) ? "MEDICATION_DOSE" : "VACCINATION_RECORD";
                    b.fields(row, new SourceRef(type, uuid(row.get("id"))), "vaccinatedAt");
                }
            }
            case "work.list", "work.get" -> b.projectRows(data, "WORK_TASK", "scheduledAt", "dueAt", "progressPercent", "status", "sourceType");
            case "stock.list", "stock.get" -> b.projectRows(data, "STOCK_ITEM", "itemKind", "itemId", "catalogStatus", "unit", "onHandQuantity", "lowStockThreshold", "lowStock");
            case "stock.ledger" -> {
                for (Object item : b.rows(data)) {
                    Map<?, ?> row = map(item);
                    SourceRef source = new SourceRef("STOCK_ITEM", uuid(row.get("stockItemId")));
                    b.fields(row, source, "itemKind", "itemId", "movementType", "quantityDelta", "balanceAfter", "unit", "sourceType", "createdAt");
                }
            }
            case "notifications.list" -> b.projectRows(data, "NOTIFICATION", "type", "priority", "sentAt", "readAt");
            case "expense.list", "expense.get" -> b.projectRows(data, "EXPENSE_RECORD", "amount", "incurredDate", "status");
            case "sale.plan.list", "sale.plan.get" -> {
                b.projectRows(data, "SALE_PLAN", "expectedSaleDate", "status");
                if (data instanceof Map<?, ?> m && m.get("estimate") instanceof Map<?, ?> estimate)
                    b.fields(estimate, new SourceRef("SALE_PLAN", uuid(m.get("id"))), "currency", "cattleCount", "totalExpectedWeightKg", "totalExpectedRevenue");
            }
            case "health.record.list", "health.record.get" -> b.projectRows(data, "HEALTH_RECORD", "observedAt", "temperature", "severity");
            case "diagnosis.history" -> {
                b.limitations.add("VISION_PRELIMINARY"); b.limitations.add("CONFIDENCE_NOT_CLINICAL");
                for (Object item : b.rows(data)) {
                    Map<?, ?> row = map(item);
                    SourceRef source = new SourceRef("DIAGNOSIS_RECORD", uuid(row.get("id")));
                    Object status = row.get("assessmentStatus");
                    if (status == null || "NOT_ASSESSED".equals(status.toString())) b.limitations.add("VISION_NOT_ASSESSED");
                    else if ("NEEDS_REVIEW".equals(status.toString())) b.limitations.add("VISION_NEEDS_REVIEW");
                    b.fields(row, source, "assessmentStatus", "policyVersion");
                    if (row.get("warningCodes") instanceof List<?> warnings)
                        for (Object warning : warnings) b.add("warningCode", warning, source);
                    b.fields(row, source, "analyzedAt", "predictedLabel", "confidence", "isHealthy", "preliminary");
                }
            }
            case "sale.transaction.list", "sale.transaction.get" -> b.projectRows(data, "SALE_TRANSACTION", "soldAt", "cattleCount", "totalWeightKg", "totalAmount");
            case "finance.summary" -> b.fields(map(data), new SourceRef("FARM", farmId), "from", "to", "currency", "transactionCount", "cattleSoldCount", "revenue", "expenses", "periodDifference");
            case "fcr.summary" -> {
                SourceRef source = new SourceRef("PRODUCTION_BATCH", uuid(intent.resourceId()));
                b.add("from", intent.from(), source); b.add("to", intent.to(), source);
                b.fields(map(data), source, "fcr", "totalFeedKg", "totalGainKg");
                Object reasons = map(data).get("reasons");
                if (reasons != null) {
                    if (!(reasons instanceof List<?> values) || values.size() > FcrPolicy.Reason.values().length) throw invalid();
                    for (Object reason : values) {
                        String code = reason instanceof FcrPolicy.Reason typed ? typed.name() : String.valueOf(reason);
                        try { FcrPolicy.Reason.valueOf(code); }
                        catch (IllegalArgumentException invalidReason) { throw invalid(); }
                        b.add("reason", code, source);
                    }
                }
            }
            case "fattening.summary" -> {
                Map<?, ?> row = map(data);
                SourceRef source = new SourceRef("PRODUCTION_BATCH", uuid(intent.resourceId()));
                b.limitations.add("EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL");
                b.add("from", intent.from(), source); b.add("to", intent.to(), source);
                b.fields(map(row.get("herd")), source, "currentActiveHeadcount", "windowMemberCount", "soldInWindowCount", "denominatorRule");
                Map<?, ?> fcrMap = map(row.get("fcr"));
                b.fields(fcrMap, source, "fcr", "totalFeedKg", "totalGainKg");
                if (fcrMap.get("reasons") instanceof List<?> values) {
                    if (values.size() > FcrPolicy.Reason.values().length) throw invalid();
                    for (Object reason : values) {
                        String code = reason instanceof FcrPolicy.Reason typed ? typed.name() : String.valueOf(reason);
                        try { FcrPolicy.Reason.valueOf(code); }
                        catch (IllegalArgumentException invalidReason) { throw invalid(); }
                        b.add("reason", code, source);
                    }
                }
                b.fields(map(row.get("feeding")), source, "activeLogCount", "unconvertedLogCount", "knownQuantityKg", "recordedFeedCost");
                b.fields(map(row.get("health")), source, "observationCount", "severeObservationCount", "treatmentCount",
                        "recordedTreatmentCost", "unknownPriceTreatmentCount", "experimentalHealthLimitation");
                b.fields(map(row.get("financial")), source, "currency", "revenue", "identifiedExpenses",
                        "periodDifference", "unresolvedExpenseGroups", "unresolvedSaleGroups");
            }
            case "herd.report" -> {
                Map<?, ?> row = map(data); SourceRef source = new SourceRef("FARM", farmId);
                b.fields(row, source, "generatedAt", "totalCattleCount", "activeCattleCount", "soldCattleCount", "exitedCattleCount", "byBarnGroupCount", "byProductionBatchGroupCount");
                b.groups(row.get("byBarn"), source, "cattleCount"); b.groups(row.get("byProductionBatch"), source, "cattleCount");
                if (Boolean.TRUE.equals(row.get("byBarnTruncated")) || Boolean.TRUE.equals(row.get("byProductionBatchTruncated"))) b.truncated = true;
            }
            case "growth.report" -> {
                Map<?, ?> row = map(data); b.fields(row, new SourceRef("FARM", farmId), "from", "to");
                b.projectRows(row.get("measurements"), "GROWTH_RECORD", "measuredAt", "weightKg", "adgKgPerDay");
            }
            case "health.report" -> {
                Map<?, ?> row = map(data); SourceRef source = new SourceRef("FARM", farmId);
                b.fields(row, source, "from", "to", "observationCount", "treatmentCount", "vaccinationCount");
                b.groups(row.get("bySeverity"), source, "severity", "count");
                if (row.get("observations") != null) b.projectRows(row.get("observations"), "HEALTH_RECORD", "observedAt", "temperature", "severity");
            }
            case "feeding.report" -> {
                Map<?, ?> row = map(data); SourceRef source = new SourceRef("FARM", farmId);
                b.fields(row, source, "from", "to", "activeLogCount", "totalCost", "byFeedTypeGroupCount");
                b.groups(row.get("byFeedType"), source, "unit", "totalQuantity", "knownQuantityKg", "convertedLogCount", "unconvertedLogCount", "totalCost");
                if (row.get("logs") != null) b.projectRows(row.get("logs"), "FEED_LOG", "fedAt", "quantity", "quantityKg", "unit", "costAmount");
                if (Boolean.TRUE.equals(row.get("byFeedTypeTruncated"))) b.truncated = true;
            }
            default -> throw invalid();
        }
        return b.build();
    }

    public Grounding general() {
        return new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false,
                BASE_LIMITATIONS, Set.of(GuidanceCode.RECORD_OBSERVATIONS, GuidanceCode.CONSULT_VETERINARIAN));
    }

    public List<Map<String, Object>> providerFacts(Grounding context) {
        return context.facts().stream().map(f -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", f.id()); value.put("field", f.field()); value.put("value", f.value()); value.put("unit", f.unit());
            return value;
        }).toList();
    }

    private static UUID uuid(Object value) {
        if (value instanceof UUID id) return id;
        if (value instanceof String s) {
            try { UUID id = UUID.fromString(s); if (id.toString().equalsIgnoreCase(s)) return id; }
            catch (IllegalArgumentException ignored) { }
        }
        throw invalid();
    }
    private static Map<?, ?> map(Object data) { if (data instanceof Map<?, ?> m) return m; throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid grounding input"); }

    private static final class Builder {
        private final String tool;
        private final Instant at;
        private final List<Fact> facts = new ArrayList<>();
        private final Set<SourceRef> sources = new LinkedHashSet<>();
        private final Set<String> limitations = new LinkedHashSet<>(BASE_LIMITATIONS);
        private boolean truncated;
        private Builder(String tool, Instant at) { this.tool = tool; this.at = at; }
        private List<?> rows(Object data) {
            if (data instanceof PageResponse<?> page) {
                if (page.page().totalElements() > page.items().size() || page.items().size() > 10) truncated = true;
                return page.items().stream().limit(10).toList();
            }
            if (data == null) throw invalid();
            return List.of(data);
        }
        private void projectRows(Object data, String type, String... fields) {
            for (Object row : rows(data)) {
                Map<?, ?> value = map(row);
                // Keep voided evidence readable as history, never as facts for a new clinical recommendation.
                if (Set.of("CARE_RECORD", "HEALTH_RECORD", "VACCINATION_RECORD").contains(type)
                        && "VOIDED".equals(value.get("recordStatus"))) continue;
                fields(value, new SourceRef(type, uuid(value.get("id"))), fields);
            }
        }
        private void groups(Object data, SourceRef source, String... fields) {
            if (data == null) return;
            if (!(data instanceof List<?> items)) throw invalid();
            if (items.size() > 10) truncated = true;
            items.stream().limit(10).forEach(row -> fields(map(row), source, fields));
        }
        private void fields(Map<?, ?> data, SourceRef source, String... fields) {
            for (String field : fields) if (data.containsKey(field)) add(field, data.get(field), source);
        }
        private void add(String field, Object raw, SourceRef source) {
            Object value = raw instanceof Enum<?> e ? e.name() : raw instanceof TemporalAccessor ? raw.toString() : raw;
            // Units are user-entered, not enums. Never send arbitrary business text to the provider.
            if (field.equals("unit") && !(value instanceof String unit
                    && Set.of("kg", "g", "t", "l", "L", "ml").contains(unit))) return;
            if (facts.size() == 30 || (source != null && !sources.contains(source) && sources.size() == 10)) { truncated = true; return; }
            Fact fact = new Fact("F" + (facts.size() + 1), field, field, value, null, source);
            List<Fact> next = new ArrayList<>(facts); next.add(fact);
            // Conservative snapshot cap also bounds the smaller provider projection and stored result.
            if (JSON.writeValueAsBytes(next).length > 11000) { truncated = true; return; }
            facts.add(fact); if (source != null) sources.add(source);
        }
        private Grounding build() {
            if (truncated) limitations.add("DATA_TRUNCATED");
            ContextStatus status = facts.isEmpty() ? ContextStatus.NO_DATA : ContextStatus.RECORDED;
            if (status == ContextStatus.NO_DATA) limitations.add("NO_RECORDED_DATA");
            return new Grounding(status, tool, at, facts, List.copyOf(sources), truncated, List.copyOf(limitations),
                    Set.of(GuidanceCode.RECORD_OBSERVATIONS, GuidanceCode.REVIEW_DATA_COMPLETENESS,
                            GuidanceCode.CONSULT_VETERINARIAN, GuidanceCode.VERIFY_IMAGE_LIMITATIONS));
        }
    }
}
