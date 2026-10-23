package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.ToolQuery;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

/** Authority-free read grammar, independent of model envelopes and transport authentication. */
public final class ToolQueryPolicy {
    private ToolQueryPolicy() { }

    private static final Set<String> CATTLE_GET_TOOLS = Set.of("cattle.get", "cattle.growth");
    private static final Set<String> LIST_TOOLS = Set.of(
            "feeding.schedule.list", "care.schedule.list", "vaccination.schedule.list",
            "feeding.log.list", "care.record.list", "vaccination.record.list", "work.list",
            "expense.list", "sale.plan.list", "health.record.list", "sale.transaction.list",
            "barn.list", "production_batch.list");
    private static final Set<String> GET_TOOLS = Set.of(
            "feeding.schedule.get", "care.schedule.get", "vaccination.schedule.get",
            "feeding.log.get", "care.record.get", "vaccination.record.get", "work.get",
            "expense.get", "sale.plan.get", "health.record.get", "diagnosis.history",
            "sale.transaction.get", "barn.get", "production_batch.get", "cattle.history");

    public static boolean supports(String name) {
        return name != null && (CATTLE_GET_TOOLS.contains(name) || GET_TOOLS.contains(name)
                || LIST_TOOLS.contains(name) || Set.of("cattle.list", "notifications.list", "finance.summary",
                "growth.report", "health.report", "feeding.report", "herd.report", "work.availability", "fcr.summary").contains(name));
    }

    /** Preserve the historical legacy cattle grammar; all other reads use their existing strict shape. */
    public static ToolQuery parse(ReadArguments arguments) {
        if (arguments == null || arguments.toolName() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent tool request");
        String name = arguments.toolName();
        if ("cattle.list".equals(name)) {
            if (arguments.resourceId() != null || arguments.search() == null || arguments.search().isBlank()
                    || arguments.search().strip().length() > 80)
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle search");
            return new ToolQuery(name, null, arguments.search(), null, null);
        }
        if (CATTLE_GET_TOOLS.contains(name)) {
            if (arguments.resourceId() == null || arguments.search() != null)
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
            try {
                return new ToolQuery(name, UUID.fromString(arguments.resourceId()), null, null, null);
            } catch (IllegalArgumentException failure) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
            }
        }
        try {
            validateRead(arguments);
        } catch (AppException failure) {
            if (CatalogReadTools.supports(name)
                    || "cattle.history".equals(name) || "work.availability".equals(name)) throw failure;
            if (OperationsReadTools.supports(name))
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent read tool arguments");
            if (FarmReportReadTools.supports(name))
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent report arguments");
            throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported agent tool");
        }
        ToolQuery.Window window = null;
        if (arguments.from() != null) {
            window = "work.availability".equals(name) || "fcr.summary".equals(name)
                    ? new ToolQuery.Times(LocalDateTime.parse(arguments.from()), LocalDateTime.parse(arguments.to()))
                    : new ToolQuery.Dates(LocalDate.parse(arguments.from()), LocalDate.parse(arguments.to()));
        }
        return new ToolQuery(name, arguments.resourceId() == null ? null : UUID.fromString(arguments.resourceId()),
                arguments.search(), window, arguments.unreadOnly());
    }

    public static void validateRead(ReadArguments arguments) {
        String name = arguments.toolName();
        String resourceId = arguments.resourceId();
        String search = arguments.search();
        String from = arguments.from();
        String to = arguments.to();
        Boolean unreadOnly = arguments.unreadOnly();
        if (arguments.missingField() != null) throw invalid();
        if ("finance.summary".equals(name) || "growth.report".equals(name)
                || "health.report".equals(name) || "feeding.report".equals(name)) {
            if (resourceId != null && (!"growth.report".equals(name) || !canonicalUuid(resourceId))
                    || search != null || unreadOnly != null || from == null || to == null
                    || !validDate(from, false) || !validDate(to, false)) throw invalid();
        } else if ("herd.report".equals(name)) {
            if (resourceId != null || search != null || from != null || to != null || unreadOnly != null) throw invalid();
        } else if ("work.availability".equals(name)) {
            if (resourceId != null || search != null || unreadOnly != null
                    || !validDate(from, true) || !validDate(to, true)) throw invalid();
            Duration length = Duration.between(LocalDateTime.parse(from), LocalDateTime.parse(to));
            if (length.isZero() || length.isNegative() || length.compareTo(Duration.ofDays(1)) > 0
                    || LocalDateTime.parse(from).getYear() < 1) throw invalid();
        } else if ("fcr.summary".equals(name)) {
            if (resourceId == null || !canonicalUuid(resourceId) || search != null || unreadOnly != null
                    || from == null || to == null || !validDate(from, true) || !validDate(to, true)) throw invalid();
        } else if (from != null || to != null) {
            throw invalid();
        } else if ("cattle.list".equals(name)) {
            if (resourceId != null || unreadOnly != null || search == null || search.isBlank() || search.length() > 80) throw invalid();
        } else if (CATTLE_GET_TOOLS.contains(name) || GET_TOOLS.contains(name)) {
            if (search != null || unreadOnly != null || resourceId == null || !canonicalUuid(resourceId)) throw invalid();
        } else if (LIST_TOOLS.contains(name)) {
            if (resourceId != null || search != null || unreadOnly != null) throw invalid();
        } else if ("notifications.list".equals(name)) {
            if (resourceId != null || search != null) throw invalid();
        } else {
            throw invalid();
        }
    }

    private static boolean validDate(String value, boolean withTime) {
        if (value == null || !value.matches(withTime
                ? "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}" : "\\d{4}-\\d{2}-\\d{2}")) return false;
        try {
            if (withTime) LocalDateTime.parse(value); else LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static boolean canonicalUuid(String value) {
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static AppException invalid() {
        // Existing externally visible code/message is retained during ownership migration.
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent could not interpret this request safely");
    }
}
