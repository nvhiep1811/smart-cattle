package com.smartcattle.core_service.domain.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.smartcattle.core_service.domain.reporting.FinancialDetailService;
import com.smartcattle.core_service.domain.reporting.FinancialSummaryService;
import com.smartcattle.core_service.domain.reporting.GrowthReportService;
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
    private final FinancialSummaryService summary;
    private final FinancialDetailService details;
    private final GrowthReportService growth;
    private final ObjectMapper json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportExportTable read(ReportExportRequest request) {
        List<String> columns = switch (request.type()) {
            case "expenses" -> List.of("id", "incurredDate", "category", "amount", "description", "cattleId", "barnId", "productionBatchId", "sourceType", "sourceId");
            case "sales" -> List.of("id", "soldAt", "buyerInfo", "documentCode", "cattleCount", "totalWeightKg", "totalAmount");
            case "growth" -> List.of("id", "cattleId", "measuredAt", "weightKg", "adgKgPerDay", "note", "createdAt");
            default -> List.of("field", "value");
        };
        JsonNode first = page(request, 0);
        String collection = request.type().equals("growth") ? "measurements" : "rows";
        long total = request.type().equals("summary") ? 0 : first.path(collection).path("page").path("totalElements").asLong();
        valid(total <= 1000, "Export exceeds 1000 rows; narrow the period or filter");
        Map<String, JsonNode> metadata = new LinkedHashMap<>();
        first.properties().forEach(e -> {
            if (!e.getKey().equals(collection)) flatten(e.getKey(), e.getValue(), metadata);
        });
        metadata.put("recordCount", LongNode.valueOf(total));
        if (request.type().equals("growth")) metadata.put("adgPolicy", TextNode.valueOf("Per measurement and cattle; not herd average. Null means no valid day interval."));
        List<List<JsonNode>> rows = new ArrayList<>();
        for (int page = 0; page * 50L < total; page++) {
            JsonNode data = page == 0 ? first : page(request, page);
            for (JsonNode row : data.path(collection).path("items")) {
                rows.add(columns.stream().map(row::path).toList());
            }
        }
        valid(rows.size() == total, "Export snapshot has inconsistent row count");
        return new ReportExportTable("SmartCattle - " + request.type(), Collections.unmodifiableMap(metadata), columns, List.copyOf(rows));
    }

    private JsonNode page(ReportExportRequest r, int page) {
        Object data = switch (r.type()) {
            case "summary" -> summary.summary(r.farmId(), r.from(), r.to());
            case "expenses" -> details.expenses(r.farmId(), r.from(), r.to(), page, 50);
            case "sales" -> details.sales(r.farmId(), r.from(), r.to(), page, 50);
            case "growth" -> growth.report(r.farmId(), r.from(), r.to(), r.cattleId(), page, 50);
            default -> throw new IllegalArgumentException("Unsupported report type");
        };
        return json.valueToTree(data);
    }

    private void flatten(String key, JsonNode value, Map<String, JsonNode> target) {
        if (value.isObject()) value.properties().forEach(e -> flatten(key + "." + e.getKey(), e.getValue(), target));
        else target.put(key, value);
    }
}
