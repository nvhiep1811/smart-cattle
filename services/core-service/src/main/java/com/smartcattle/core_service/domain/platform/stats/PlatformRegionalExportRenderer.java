package com.smartcattle.core_service.domain.platform.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BigIntegerNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.reporting.export.ReportExportRenderer;
import com.smartcattle.core_service.domain.reporting.export.ReportExportTable;
import java.io.IOException;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Adapts only detached platform aggregates to the existing safe PDF/XLSX renderer. */
@Component
@RequiredArgsConstructor
public class PlatformRegionalExportRenderer {
    private final ReportExportRenderer renderer;

    public byte[] render(String scope, RegionalStatsResponse snapshot, String format) throws IOException {
        String outputFormat = switch (format) {
            case "PDF" -> "pdf";
            case "XLSX" -> "xlsx";
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "format must be PDF or XLSX");
        };
        Map<String, JsonNode> metadata = new LinkedHashMap<>();
        metadata.put("scope", TextNode.valueOf(scope == null ? "vn" : scope));
        metadata.put("from", TextNode.valueOf(snapshot.from().toString()));
        metadata.put("to", TextNode.valueOf(snapshot.to().toString()));
        metadata.put("currency", TextNode.valueOf("VND"));
        metadata.put("recordCount", LongNode.valueOf(snapshot.items().size()));
        BigInteger farms = BigInteger.ZERO, fresh = BigInteger.ZERO, revenue = BigInteger.ZERO;
        for (var item : snapshot.items()) {
            farms = farms.add(BigInteger.valueOf(item.totalFarms()));
            fresh = fresh.add(BigInteger.valueOf(item.newFarms()));
            revenue = revenue.add(BigInteger.valueOf(item.subscriptionRevenueVnd()));
        }
        metadata.put("totalFarms", BigIntegerNode.valueOf(farms));
        metadata.put("newFarms", BigIntegerNode.valueOf(fresh));
        metadata.put("subscriptionRevenueVnd", BigIntegerNode.valueOf(revenue));
        List<List<JsonNode>> rows = snapshot.items().stream().map(item -> List.<JsonNode>of(
                TextNode.valueOf(item.code()), TextNode.valueOf(item.name()), LongNode.valueOf(item.totalFarms()),
                LongNode.valueOf(item.newFarms()), LongNode.valueOf(item.subscriptionRevenueVnd()))).toList();
        return renderer.render(new ReportExportTable("SmartCattle - platform regional statistics", metadata,
                List.of("code", "name", "totalFarms", "newFarms", "subscriptionRevenueVnd"), rows), outputFormat);
    }
}
