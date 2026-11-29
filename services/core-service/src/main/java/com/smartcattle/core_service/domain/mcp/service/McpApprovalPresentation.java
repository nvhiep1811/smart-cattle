package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos.PreviewRow;
import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** Browser-only presentation of the saved command, after the human has been authorized. */
@Component
@RequiredArgsConstructor
class McpApprovalPresentation {
    private final MessageSource messages;
    private final CatalogLookup catalog;
    private final FeedTypeLookup feeds;
    private final CattleCodeLookup cattle;
    private final FarmAssigneeLookup assignees;
    private final OperationsClock clock;

    String title(String action, Locale locale) {
        return text("approval.action." + action, locale, text("approval.heading", locale, "Review a proposal"));
    }

    String deadline(Instant instant, Locale locale) {
        var at = instant.atZone(clock.clock().getZone());
        return date(at.toLocalDate(), locale) + " " + time(at.toLocalTime())
                + " (" + at.getZone().getId() + ", UTC" + ("Z".equals(at.getOffset().getId())
                ? "+00:00" : at.getOffset().getId()) + ")";
    }

    List<PreviewRow> rows(UUID farm, Map<String, Object> values, boolean ownerOnly, String capturedFeedUnit, Locale locale) {
        UUID feedId = uuid(values.get("feedTypeId"));
        var feed = feedId == null ? null : feeds.display(farm, feedId).orElse(null);
        return values.entrySet().stream().filter(entry -> present(entry.getValue()))
                .filter(entry -> !"cattleId".equals(entry.getKey()) || !present(values.get("cattleCode")))
                .map(entry -> {
                    String key = entry.getKey();
                    String label = text("approval.field." + key, locale, null);
                    if (label == null) return null; // Available in technical details, never reinterpreted.
                    if ("assignedMembershipId".equals(key) && ownerOnly) {
                        UUID memberId = uuid(entry.getValue());
                        var name = memberId == null ? unverified(locale)
                                : assignees.displayActiveAssignee(farm, memberId).orElseGet(() -> unverified(locale));
                        return new PreviewRow(label, name);
                    }
                    return new PreviewRow(label, value(farm, key, entry.getValue(), feed, capturedFeedUnit, locale));
                }).filter(Objects::nonNull).toList();
    }

    private String value(UUID farm, String key, Object raw, FeedTypeLookup.Display feed, String capturedFeedUnit, Locale locale) {
        return switch (key) {
            case "barnId", "fromBarnId", "toBarnId", "productionBatchId", "cattleId" ->
                    displayTarget(farm, key, raw, locale);
            case "feedTypeId" -> feed == null ? unverified(locale) : feed.name();
            case "assignedMembershipId", "scheduleId", "targetId", "executionSessionId" ->
                    text("approval.reference.details", locale, "See technical details");
            case "plannedQuantity", "actualQuantity" -> quantity(raw, capturedFeedUnit, locale);
            case "weightKg", "expectedWeightKg" -> number(raw, locale) + " kg";
            case "durationMinutes" -> messages.getMessage("approval.duration.minutes", new Object[]{raw}, locale);
            case "frequency", "priority", "targetScope", "status", "preparationStatus" ->
                    text("approval.value." + raw, locale, raw.toString());
            case "scheduledAt", "busyUntil", "dueAt", "occurrenceAt", "performedAt", "fedAt",
                    "vaccinatedAt", "measuredAt", "movedAt", "pickupAt" -> localDateTime(raw, locale);
            case "scheduledDate", "startDate", "endDate", "expectedSaleDate" -> localDate(raw, locale);
            case "scheduledTime" -> localTime(raw);
            case "cattleIds" -> cattleList(farm, raw, locale);
            case "items" -> saleItems(farm, raw, locale);
            default -> raw.toString();
        };
    }

    private String cattleList(UUID farm, Object raw, Locale locale) {
        if (!(raw instanceof List<?> ids)) return unverified(locale);
        if (ids.isEmpty()) return text("approval.no.cattle", locale, "No cattle selected");
        var names = new ArrayList<>(ids.stream().limit(20)
                .map(id -> displayTarget(farm, "cattleId", id, locale)).toList());
        if (ids.size() > 20) names.add(messages.getMessage("approval.more.items", new Object[]{ids.size() - 20}, locale));
        return String.join("\n", names);
    }

    private String saleItems(UUID farm, Object raw, Locale locale) {
        if (!(raw instanceof List<?> items)) return unverified(locale);
        if (items.isEmpty()) return text("approval.no.cattle", locale, "No cattle selected");
        var result = new ArrayList<String>();
        for (Object item : items.stream().limit(20).toList()) {
            if (!(item instanceof Map<?, ?> fields)) continue;
            var row = new ArrayList<String>();
            for (String key : List.of("cattleId", "expectedWeightKg", "expectedPricePerKg", "preparationStatus", "note")) {
                Object field = fields.get(key);
                if (present(field)) row.add(text("approval.field." + key, locale, key) + ": " + value(farm, key, field, null, null, locale));
            }
            result.add(String.join(" · ", row));
        }
        if (items.size() > 20) result.add(messages.getMessage("approval.more.items", new Object[]{items.size() - 20}, locale));
        return String.join("\n", result);
    }

    private String displayTarget(UUID farm, String key, Object raw, Locale locale) {
        UUID id = uuid(raw);
        if (id == null) return unverified(locale);
        var name = switch (key) {
            case "productionBatchId" -> catalog.displayBatchName(farm, id);
            case "cattleId" -> cattle.displayCode(farm, id);
            default -> catalog.displayBarnName(farm, id);
        };
        return name.filter(McpApprovalPresentation::present).orElseGet(() -> unverified(locale));
    }

    private String quantity(Object raw, String capturedFeedUnit, Locale locale) {
        return number(raw, locale) + " " + (capturedFeedUnit == null
                ? text("approval.unit.unverified", locale, "(unit not verified)") : capturedFeedUnit);
    }

    private static UUID uuid(Object value) {
        if (value == null) return null;
        try { return UUID.fromString(value.toString()); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private static String number(Object value, Locale locale) {
        if (!(value instanceof Number numeric)) return value.toString();
        var format = NumberFormat.getNumberInstance(locale);
        format.setGroupingUsed(false);
        format.setMaximumFractionDigits(30);
        return format.format(numeric);
    }

    private static boolean present(Object value) { return value != null && !value.toString().isBlank(); }

    private static String date(LocalDate value, Locale locale) {
        return "vi".equals(locale.getLanguage()) ? value.format(DateTimeFormatter.ofPattern("dd/MM/uuuu")) : value.toString();
    }

    private static String time(LocalTime value) { return value.toString(); }

    private static String localDate(Object raw, Locale locale) {
        try { return date(LocalDate.parse(raw.toString()), locale); }
        catch (DateTimeParseException invalid) { return raw.toString(); }
    }

    private static String localTime(Object raw) {
        try { return time(LocalTime.parse(raw.toString())); }
        catch (DateTimeParseException invalid) { return raw.toString(); }
    }

    private static String localDateTime(Object raw, Locale locale) {
        try {
            var at = LocalDateTime.parse(raw.toString());
            return date(at.toLocalDate(), locale) + " " + time(at.toLocalTime());
        } catch (DateTimeParseException invalid) { return raw.toString(); }
    }

    private String unverified(Locale locale) {
        return text("approval.reference.unverified", locale, "Name not verified; see technical details");
    }

    private String text(String key, Locale locale, String fallback) {
        return messages.getMessage(key, null, fallback, locale);
    }
}
