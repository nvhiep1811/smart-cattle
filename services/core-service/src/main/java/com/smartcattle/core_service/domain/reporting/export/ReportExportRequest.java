package com.smartcattle.core_service.domain.reporting.export;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.util.MultiValueMap;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

public record ReportExportRequest(String type, String format, UUID farmId, LocalDate from, LocalDate to,
                                  UUID cattleId, UUID batchId, LocalDateTime timestampFrom,
                                  LocalDateTime timestampTo) {
    private static final Set<String> TYPES = Set.of(
            "summary", "expenses", "sales", "growth", "herd", "health", "feeding", "fcr");

    public ReportExportRequest(String type, String format, UUID farmId, LocalDate from, LocalDate to,
                               UUID cattleId) {
        this(type, format, farmId, from, to, cattleId, null, null, null);
    }

    public static ReportExportRequest parse(String type, UUID farm, MultiValueMap<String, String> query) {
        valid(TYPES.contains(type), "Unsupported report type");
        if (query == null) throw new AppException(ErrorCode.INVALID_INPUT, "Export query parameters are required");

        Set<String> allowed = allowedParameters(type);
        valid(allowed.containsAll(query.keySet())
                        && query.values().stream().allMatch(values -> values.size() == 1
                        && values.getFirst() != null && !values.getFirst().isBlank()),
                "Unknown, repeated, or empty export parameter");

        String format = required(query, "format");
        valid("pdf".equals(format) || "xlsx".equals(format), "format must be pdf or xlsx");
        if (type.equals("herd")) {
            return new ReportExportRequest(type, format, farm, null, null, null, null, null, null);
        }
        if (type.equals("fcr")) return parseFcr(farm, format, query);
        return parseDateReport(type, farm, format, query);
    }

    private static Set<String> allowedParameters(String type) {
        return switch (type) {
            case "herd" -> Set.of("format");
            case "health", "feeding", "summary", "expenses", "sales" -> Set.of("from", "to", "format");
            case "growth" -> Set.of("from", "to", "format", "cattleId");
            case "fcr" -> Set.of("batchId", "from", "to", "format");
            default -> Set.of();
        };
    }

    private static ReportExportRequest parseDateReport(String type, UUID farm, String format,
                                                       MultiValueMap<String, String> query) {
        valid(query.containsKey("from") && query.containsKey("to"), "from and to are required");
        try {
            LocalDate from = LocalDate.parse(required(query, "from"));
            LocalDate to = LocalDate.parse(required(query, "to"));
            valid(from.isBefore(to) && Duration.between(from.atStartOfDay(), to.atStartOfDay())
                    .compareTo(Duration.ofDays(366)) <= 0,
                    "Report period must be [from,to) and at most 366 days");
            UUID cattle = query.containsKey("cattleId") ? UUID.fromString(required(query, "cattleId")) : null;
            return new ReportExportRequest(type, format, farm, from, to, cattle, null, null, null);
        } catch (DateTimeParseException | IllegalArgumentException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid export date or cattleId");
        }
    }

    private static ReportExportRequest parseFcr(UUID farm, String format, MultiValueMap<String, String> query) {
        valid(query.containsKey("batchId") && query.containsKey("from") && query.containsKey("to"),
                "batchId, from, and to are required for FCR export");
        try {
            UUID batch = UUID.fromString(required(query, "batchId"));
            LocalDateTime from = LocalDateTime.parse(required(query, "from"));
            LocalDateTime to = LocalDateTime.parse(required(query, "to"));
            valid(from.isBefore(to) && Duration.between(from, to).compareTo(Duration.ofDays(366)) <= 0,
                    "FCR period must be positive and at most 366 days");
            return new ReportExportRequest("fcr", format, farm, null, null, null, batch, from, to);
        } catch (DateTimeParseException | IllegalArgumentException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid FCR batchId or timestamp");
        }
    }

    private static String required(MultiValueMap<String, String> query, String name) {
        String value = query.getFirst(name);
        valid(value != null && !value.isBlank(), "Query parameter '" + name + "' is required");
        return value;
    }
}
