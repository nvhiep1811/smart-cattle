package com.smartcattle.core_service.domain.reporting.export;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.util.MultiValueMap;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

public record ReportExportRequest(String type, String format, UUID farmId, LocalDate from, LocalDate to, UUID cattleId) {
    public static ReportExportRequest parse(String type, UUID farm, MultiValueMap<String, String> query) {
        valid(Set.of("summary", "expenses", "sales", "growth").contains(type), "Unsupported report type");
        Set<String> allowed = type.equals("growth") ? Set.of("from", "to", "format", "cattleId") : Set.of("from", "to", "format");
        valid(query.keySet().stream().allMatch(allowed::contains) && query.values().stream().allMatch(v -> v.size() == 1),
                "Unknown or repeated export parameter");
        String format = query.getFirst("format");
        valid("pdf".equals(format) || "xlsx".equals(format), "format must be pdf or xlsx");
        valid(query.getFirst("from") != null && query.getFirst("to") != null, "from and to are required");
        try {
            return new ReportExportRequest(type, format, farm, LocalDate.parse(query.getFirst("from")),
                    LocalDate.parse(query.getFirst("to")), query.containsKey("cattleId") ? UUID.fromString(query.getFirst("cattleId")) : null);
        } catch (DateTimeParseException | IllegalArgumentException ex) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid export date or cattleId");
        }
    }
}
