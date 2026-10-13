package com.smartcattle.core_service.domain.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.smartcattle.core_service.domain.operations.fcr.FcrService;
import com.smartcattle.core_service.domain.reporting.service.FinancialDetailService;
import com.smartcattle.core_service.domain.reporting.service.FinancialSummaryService;
import com.smartcattle.core_service.domain.reporting.service.FeedingReportService;
import com.smartcattle.core_service.domain.reporting.service.GrowthReportService;
import com.smartcattle.core_service.domain.reporting.service.HealthReportService;
import com.smartcattle.core_service.domain.reporting.service.HerdReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class ReportExportReader {
    private static final int MAX_ROWS = 1_000;

    private final FinancialSummaryService summary;
    private final FinancialDetailService details;
    private final GrowthReportService growth;
    private final HerdReportService herd;
    private final HealthReportService health;
    private final FeedingReportService feeding;
    private final FcrService fcr;
    private final ObjectMapper json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportExportTable read(ReportExportRequest request) {
        JsonNode first = page(request, 0);
        if (request.type().equals("herd")) return herdTable(first);

        List<String> columns = columns(request.type());
        String collection = collection(request.type());
        long total = switch (request.type()) {
            case "summary" -> 0;
            case "fcr" -> first.path(collection).size();
            default -> first.path(collection).path("page").path("totalElements").asLong();
        };
        valid(total <= MAX_ROWS, "Export exceeds 1000 rows; narrow the period or filter");
        Map<String, JsonNode> metadata = new LinkedHashMap<>();
        first.properties().forEach(e -> {
            if (!e.getKey().equals(collection)) flatten(e.getKey(), e.getValue(), metadata);
        });
        metadata.put("recordCount", LongNode.valueOf(total));
        if (request.type().equals("growth")) metadata.put("adgPolicy", TextNode.valueOf("Per measurement and cattle; not herd average. Null means no valid day interval."));
        List<List<JsonNode>> rows = new ArrayList<>();
        if (request.type().equals("fcr")) {
            appendRows(first.path(collection), columns, rows);
        } else {
            for (int page = 0; page * 50L < total; page++) {
                JsonNode data = page == 0 ? first : page(request, page);
                appendRows(data.path(collection).path("items"), columns, rows);
            }
        }
        valid(rows.size() == total, "Export snapshot has inconsistent row count");
        return new ReportExportTable("SmartCattle - " + request.type(), Collections.unmodifiableMap(metadata), columns, List.copyOf(rows));
    }

    private ReportExportTable herdTable(JsonNode report) {
        Map<String, JsonNode> metadata = new LinkedHashMap<>();
        report.properties().forEach(entry -> {
            if (!entry.getKey().equals("byBarn") && !entry.getKey().equals("byProductionBatch")) {
                flatten(entry.getKey(), entry.getValue(), metadata);
            }
        });
        List<String> columns = List.of("dimension", "id", "name", "unassigned", "cattleCount");
        List<List<JsonNode>> rows = new ArrayList<>();
        addLifecycleRow(rows, "ACTIVE", report.path("activeCattleCount"));
        addLifecycleRow(rows, "SOLD", report.path("soldCattleCount"));
        addLifecycleRow(rows, "EXITED", report.path("exitedCattleCount"));
        appendGroups(rows, "barn", report.path("byBarn"));
        appendGroups(rows, "productionBatch", report.path("byProductionBatch"));
        valid(rows.size() <= MAX_ROWS, "Export exceeds 1000 rows; narrow the report scope");
        metadata.put("recordCount", LongNode.valueOf(rows.size()));
        return new ReportExportTable("SmartCattle - herd", Collections.unmodifiableMap(metadata), columns,
                List.copyOf(rows));
    }

    private void addLifecycleRow(List<List<JsonNode>> rows, String status, JsonNode count) {
        rows.add(List.of(TextNode.valueOf("lifecycle"), NullNode.getInstance(), TextNode.valueOf(status),
                BooleanNode.FALSE, count));
    }

    private void appendGroups(List<List<JsonNode>> rows, String dimension, JsonNode groups) {
        for (JsonNode group : groups) {
            rows.add(List.of(TextNode.valueOf(dimension), group.path("id"), group.path("name"),
                    group.path("unassigned"), group.path("cattleCount")));
        }
    }

    private void appendRows(JsonNode source, List<String> columns, List<List<JsonNode>> rows) {
        for (JsonNode row : source) rows.add(columns.stream().map(row::path).toList());
    }

    private List<String> columns(String type) {
        return switch (type) {
            case "expenses" -> List.of("id", "incurredDate", "category", "amount", "description", "cattleId", "barnId", "productionBatchId", "sourceType", "sourceId");
            case "sales" -> List.of("id", "soldAt", "buyerInfo", "documentCode", "cattleCount", "totalWeightKg", "totalAmount");
            case "growth" -> List.of("id", "cattleId", "measuredAt", "weightKg", "adgKgPerDay", "note", "createdAt");
            case "health" -> List.of("id", "cattleId", "observedAt", "symptoms", "temperature", "severity", "followUp", "note");
            case "feeding" -> List.of("id", "feedTypeId", "unit", "fedAt", "quantity", "quantityKg", "unitPrice", "costAmount", "barnId", "productionBatchId", "note");
            case "fcr" -> List.of("cattleId", "from", "fromKg", "to", "toKg");
            default -> List.of("field", "value");
        };
    }

    private String collection(String type) {
        return switch (type) {
            case "growth" -> "measurements";
            case "health" -> "observations";
            case "feeding" -> "logs";
            case "fcr" -> "boundaries";
            default -> "rows";
        };
    }

    private JsonNode page(ReportExportRequest r, int page) {
        Object data = switch (r.type()) {
            case "summary" -> summary.summary(r.farmId(), r.from(), r.to());
            case "expenses" -> details.expenses(r.farmId(), r.from(), r.to(), page, 50);
            case "sales" -> details.sales(r.farmId(), r.from(), r.to(), page, 50);
            case "growth" -> growth.report(r.farmId(), r.from(), r.to(), r.cattleId(), page, 50);
            case "herd" -> herd.report(r.farmId());
            case "health" -> health.report(r.farmId(), r.from(), r.to(), page, 50);
            case "feeding" -> feeding.report(r.farmId(), r.from(), r.to(), page, 50);
            case "fcr" -> fcr.evaluate(r.farmId(), r.batchId(), r.timestampFrom(), r.timestampTo());
            default -> throw new IllegalArgumentException("Unsupported report type");
        };
        return json.valueToTree(data);
    }

    private void flatten(String key, JsonNode value, Map<String, JsonNode> target) {
        if (value.isObject()) value.properties().forEach(e -> flatten(key + "." + e.getKey(), e.getValue(), target));
        else if (value.isArray()) {
            valid(value.size() <= MAX_ROWS, "Export metadata array exceeds 1000 entries");
            target.put(key + ".count", LongNode.valueOf(value.size()));
            for (int index = 0; index < value.size(); index++) {
                flatten(key + "[" + index + "]", value.get(index), target);
            }
        } else target.put(key, value);
    }
}
