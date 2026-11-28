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
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ToolQueryPolicy.class);
    private ToolQueryPolicy() { }

    private static final Set<String> CATTLE_GET_TOOLS = Set.of("cattle.get", "cattle.growth");
    private static final Set<String> ANIMAL_CODE_REQUIRED_TOOLS = Set.of("cattle.get", "cattle.growth", "cattle.history");
    private static final Set<String> ANIMAL_CODE_OPTIONAL_TOOLS = Set.of("vaccination.record.list", "growth.report");
    private static final Set<String> OPTIONAL_NAME_SEARCH_TOOLS = Set.of("stock.list", "feed.type.list", "work.assignee.list");
    private static final Set<String> LIST_TOOLS = Set.of(
            "feeding.schedule.list", "care.schedule.list", "vaccination.schedule.list",
            "feeding.log.list", "care.record.list", "vaccination.record.list", "work.list",
            "expense.list", "sale.plan.list", "health.record.list", "sale.transaction.list",
            "barn.list", "production_batch.list", "health.case.list", "review.queue", "field.request.list");
    private static final Set<String> GET_TOOLS = Set.of(
            "feeding.schedule.get", "care.schedule.get", "vaccination.schedule.get",
            "feeding.log.get", "care.record.get", "vaccination.record.get", "work.get",
            "expense.get", "sale.plan.get", "health.record.get", "diagnosis.history",
            "sale.transaction.get", "barn.get", "production_batch.get", "cattle.history",
            "stock.get", "stock.ledger");

    public static boolean supports(String name) {
        return name != null && (CATTLE_GET_TOOLS.contains(name) || GET_TOOLS.contains(name)
                || LIST_TOOLS.contains(name) || OPTIONAL_NAME_SEARCH_TOOLS.contains(name)
                || Set.of("cattle.list", "notifications.list", "finance.summary",
                "growth.report", "health.report", "feeding.report", "herd.report", "work.availability",
                "fcr.summary", "fattening.summary").contains(name));
    }

    /** Preserve the historical legacy cattle grammar; all other reads use their existing strict shape. */
    public static ToolQuery parse(ReadArguments arguments) {
        if (arguments == null || arguments.toolName() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent tool request");
        String name = arguments.toolName();
        arguments = fcrLot(arguments);
        if ("cattle.list".equals(name)) {
            if (arguments.resourceId() != null || arguments.cattleCode() != null
                    || arguments.search() == null || arguments.search().isBlank()
                    || arguments.search().strip().length() > 80)
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle search");
            return new ToolQuery(name, null, arguments.search(), null, null, null);
        }
        if (CATTLE_GET_TOOLS.contains(name)) {
            boolean hasId = arguments.resourceId() != null;
            boolean hasCode = arguments.cattleCode() != null;
            if (hasId == hasCode || arguments.search() != null || arguments.from() != null
                    || arguments.to() != null || arguments.unreadOnly() != null || arguments.missingField() != null)
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
            if (hasCode) {
                String code = normalizeCattleCode(arguments.cattleCode());
                if (code == null) throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
                return new ToolQuery(name, null, null, null, null, code);
            }
            try {
                return new ToolQuery(name, UUID.fromString(arguments.resourceId()), null, null, null, null);
            } catch (IllegalArgumentException failure) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
            }
        }
        try {
            validateRead(arguments);
        } catch (AppException failure) {
            // The shape only (no user text): which arguments came, and the period bounds.
            LOG.info("Agent read arguments refused: tool={} resourceId={} search={} from={} to={} unreadOnly={} cattleCode={}",
                    name, arguments.resourceId() == null ? "-" : canonicalUuid(arguments.resourceId()) ? "uuid" : "text",
                    arguments.search() == null ? "-" : "text", arguments.from(), arguments.to(), arguments.unreadOnly(),
                    arguments.cattleCode() == null ? "-" : "code");
            if (CatalogReadTools.supports(name) || "work.availability".equals(name)) throw failure;
            if ("cattle.history".equals(name))
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid cattle identifier");
            if (OperationsReadTools.supports(name))
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent read tool arguments");
            if (FarmReportReadTools.supports(name))
                throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent report arguments");
            throw new AppException(ErrorCode.INVALID_INPUT, "Unsupported agent tool");
        }
        ToolQuery.Window window = null;
        if (arguments.from() != null) {
            window = "work.availability".equals(name) || "fcr.summary".equals(name) || "fattening.summary".equals(name)
                    ? new ToolQuery.Times(LocalDateTime.parse(arguments.from()), LocalDateTime.parse(arguments.to()))
                    : new ToolQuery.Dates(LocalDate.parse(arguments.from()), LocalDate.parse(arguments.to()));
        }
        return new ToolQuery(name, arguments.resourceId() == null ? null : UUID.fromString(arguments.resourceId()),
                arguments.search(), window, arguments.unreadOnly(), normalizeCattleCode(arguments.cattleCode()));
    }

    /**
     * FCR reads as the model tends to write them: a lot's name in resourceId moves to search, and a bare date
     * (YYYY-MM-DD) means its start (00:00). Other tools are left as they are.
     */
    public static ReadArguments fcrLot(ReadArguments a) {
        if (a == null || !("fcr.summary".equals(a.toolName()) || "fattening.summary".equals(a.toolName()))) return a;
        String resourceId = a.resourceId(), search = a.search();
        if (resourceId != null && !canonicalUuid(resourceId) && (search == null || search.isBlank())) {
            search = resourceId;
            resourceId = null;
        }
        return new ReadArguments(a.toolName(), resourceId, search, dayStart(a.from()), dayStart(a.to()), a.unreadOnly(),
                a.missingField(), a.cattleCode());
    }

    private static String dayStart(String value) {
        return value != null && value.matches("\\d{4}-\\d{2}-\\d{2}") ? value + "T00:00:00" : value;
    }

    public static void validateRead(ReadArguments arguments) {
        arguments = fcrLot(arguments);
        String name = arguments.toolName();
        String resourceId = arguments.resourceId();
        String cattleCode = arguments.cattleCode();
        String search = arguments.search();
        String from = arguments.from();
        String to = arguments.to();
        Boolean unreadOnly = arguments.unreadOnly();
        if (arguments.missingField() != null) throw invalid();
        if (cattleCode != null) {
            if ((!ANIMAL_CODE_REQUIRED_TOOLS.contains(name) && !ANIMAL_CODE_OPTIONAL_TOOLS.contains(name))
                    || resourceId != null || normalizeCattleCode(cattleCode) == null) {
                throw invalid();
            }
        }
        if ("finance.summary".equals(name) || "growth.report".equals(name)
                || "health.report".equals(name) || "feeding.report".equals(name)) {
            if ("growth.report".equals(name)) {
                if ((resourceId != null && !canonicalUuid(resourceId))
                        || search != null || unreadOnly != null || from == null || to == null
                        || !validDate(from, false) || !validDate(to, false)) throw invalid();
            } else {
                if (resourceId != null || cattleCode != null
                        || search != null || unreadOnly != null || from == null || to == null
                        || !validDate(from, false) || !validDate(to, false)) throw invalid();
            }
        } else if ("herd.report".equals(name)) {
            if (resourceId != null || search != null || from != null || to != null || unreadOnly != null) throw invalid();
        } else if ("work.availability".equals(name)) {
            if (resourceId != null || search != null || unreadOnly != null
                    || !validDate(from, true) || !validDate(to, true)) throw invalid();
            Duration length = Duration.between(LocalDateTime.parse(from), LocalDateTime.parse(to));
            if (length.isZero() || length.isNegative() || length.compareTo(Duration.ofDays(1)) > 0
                    || LocalDateTime.parse(from).getYear() < 1) throw invalid();
        } else if ("fcr.summary".equals(name) || "fattening.summary".equals(name)) {
            // The lot by its UUID or by its name (one of them); the period as both bounds, or none (latest weigh rounds).
            boolean byId = resourceId != null && canonicalUuid(resourceId) && search == null;
            boolean byName = resourceId == null && search != null && !search.isBlank() && search.strip().length() <= 120;
            boolean period = (from == null && to == null) || (from != null && to != null && validDate(from, true) && validDate(to, true));
            if (!(byId || byName) || unreadOnly != null || !period) throw invalid();
        } else if (from != null && ("feeding.schedule.list".equals(name) || "care.schedule.list".equals(name))) {
            // The lots' care calendar of named days: [from,to) of one to seven whole days.
            if (resourceId != null || search != null || unreadOnly != null || to == null
                    || !validDate(from, false) || !validDate(to, false)) throw invalid();
            long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(from), LocalDate.parse(to));
            if (days < 1 || days > 7) throw invalid();
        } else if (from != null || to != null) {
            throw invalid();
        } else if ("cattle.list".equals(name)) {
            if (resourceId != null || unreadOnly != null || search == null || search.isBlank() || search.length() > 80) throw invalid();
        } else if (ANIMAL_CODE_REQUIRED_TOOLS.contains(name)) {
            boolean hasId = resourceId != null;
            boolean hasCode = cattleCode != null;
            if (search != null || unreadOnly != null || hasId == hasCode || (hasId && !canonicalUuid(resourceId))) throw invalid();
        } else if (GET_TOOLS.contains(name)) {
            if (search != null || unreadOnly != null || resourceId == null || !canonicalUuid(resourceId)) throw invalid();
        } else if ("vaccination.record.list".equals(name)) {
            if (search != null || unreadOnly != null || (resourceId != null && !canonicalUuid(resourceId))) throw invalid();
        } else if (OPTIONAL_NAME_SEARCH_TOOLS.contains(name)) {
            if (resourceId != null || cattleCode != null || unreadOnly != null
                    || (search != null && (search.isBlank() || search.length() > 80))) throw invalid();
        } else if (LIST_TOOLS.contains(name)) {
            if (resourceId != null || search != null || unreadOnly != null) throw invalid();
        } else if ("notifications.list".equals(name)) {
            if (resourceId != null || search != null) throw invalid();
        } else {
            throw invalid();
        }
    }

    /** Validate partial arguments carried during multi-turn clarification, keeping UUID and time checks in policy. */
    public static void validatePartialClarification(ReadArguments arguments) {
        String name = arguments.toolName();
        String resourceId = arguments.resourceId();
        String cattleCode = arguments.cattleCode();
        String search = arguments.search();
        String from = arguments.from();
        String to = arguments.to();
        Boolean unreadOnly = arguments.unreadOnly();
        if (resourceId != null && cattleCode != null) throw invalid();
        if (cattleCode != null && ((!ANIMAL_CODE_REQUIRED_TOOLS.contains(name) && !ANIMAL_CODE_OPTIONAL_TOOLS.contains(name))
                || normalizeCattleCode(cattleCode) == null)) throw invalid();
        if (resourceId != null && !canonicalUuid(resourceId)) throw invalid();
        if (search != null && (search.isBlank() || search.strip().length() > 80)) throw invalid();
        if (unreadOnly != null && !"notifications.list".equals(name)) throw invalid();
        if (from != null && !validDate(from, false) && !validDate(from, true)) throw invalid();
        if (to != null && !validDate(to, false) && !validDate(to, true)) throw invalid();
    }

    private static String normalizeCattleCode(String value) {
        if (value == null || value.isBlank()) return null;
        if (value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7F)) return null;
        String trimmed = value.trim();
        if (trimmed.length() > 64) return null;
        return trimmed;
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
