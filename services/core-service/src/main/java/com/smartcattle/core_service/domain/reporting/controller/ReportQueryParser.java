package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import org.springframework.util.MultiValueMap;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

public final class ReportQueryParser {
    private static final Set<String> DATE_PAGE_KEYS = Set.of("from", "to", "page", "size");

    private ReportQueryParser() { }

    public static void requireNoParameters(MultiValueMap<String, String> query) {
        if (query != null && !query.isEmpty()) {
            throw invalid("This report does not accept query parameters");
        }
    }

    public static DatePage parseDatePage(MultiValueMap<String, String> query) {
        if (query != null && !DATE_PAGE_KEYS.containsAll(query.keySet())) {
            throw invalid("Only from, to, page, and size query parameters are accepted");
        }

        LocalDate from = parseDate(singleValue(query, "from", true), "from");
        LocalDate to = parseDate(singleValue(query, "to", true), "to");
        if (!from.isBefore(to) || ChronoUnit.DAYS.between(from, to) > 366) {
            throw invalid("Report period must be [from,to) and at most 366 days");
        }

        int page = parseInteger(singleValue(query, "page", false), 0, "page");
        int size = parseInteger(singleValue(query, "size", false), 20, "size");
        PageResponse.validate(page, size);
        return new DatePage(from, to, page, size);
    }

    private static LocalDate parseDate(String value, String name) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalid("Query parameter '" + name + "' must be an ISO date");
        }
    }

    private static String singleValue(MultiValueMap<String, String> query, String name, boolean required) {
        List<String> values = query == null ? null : query.get(name);
        if (values == null) {
            if (required) throw invalid("Query parameter '" + name + "' is required");
            return null;
        }
        if (values.size() != 1 || values.getFirst() == null || values.getFirst().isBlank()) {
            throw invalid("Query parameter '" + name + "' must be supplied once with a value");
        }
        return values.getFirst();
    }

    private static int parseInteger(String value, int defaultValue, String name) {
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw invalid("Query parameter '" + name + "' must be an integer");
        }
    }

    private static AppException invalid(String message) {
        return new AppException(ErrorCode.INVALID_INPUT, message);
    }

    public record DatePage(LocalDate from, LocalDate to, int page, int size) { }
}
