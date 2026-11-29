package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Single closed policy table for all read tools across Agent, MCP, advice replay, and output projection. */
public final class ReadToolAccessPolicy {
    private ReadToolAccessPolicy() { }

    public enum PayloadShape { SINGLE_OBJECT, PAGED_ITEMS, COMPOSITE_REPORT }

    public enum ProjectionMode { FIELD_WHITELIST }

    public record Descriptor(
            String toolName,
            boolean ownerOnly,
            boolean agentExposed,
            boolean mcpExposed,
            PayloadShape payloadShape,
            ProjectionMode projectionMode,
            String reviewedSchemaName) { }

    private static final Map<String, Descriptor> DESCRIPTORS = buildDescriptors();

    private static Map<String, Descriptor> buildDescriptors() {
        Map<String, Descriptor> map = new LinkedHashMap<>();
        // Shared Agent + MCP cattle & catalog reads (8)
        register(map, "cattle.get", false, true, true, PayloadShape.SINGLE_OBJECT, "CATTLE_PROFILE");
        register(map, "cattle.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "cattle.growth", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "cattle.history", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "barn.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "barn.get", false, true, true, PayloadShape.SINGLE_OBJECT, "BARN_PROFILE");
        register(map, "production_batch.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "production_batch.get", false, true, true, PayloadShape.SINGLE_OBJECT, "BATCH_PROFILE");

        // Shared Agent + MCP operations reads (15)
        register(map, "feeding.schedule.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "feeding.schedule.get", false, true, true, PayloadShape.SINGLE_OBJECT, "FEEDING_SCHEDULE_PROFILE");
        register(map, "care.schedule.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "care.schedule.get", false, true, true, PayloadShape.SINGLE_OBJECT, "CARE_SCHEDULE_PROFILE");
        register(map, "vaccination.schedule.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "vaccination.schedule.get", false, true, true, PayloadShape.SINGLE_OBJECT, "VACCINATION_SCHEDULE_PROFILE");
        register(map, "feeding.log.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "feeding.log.get", false, true, true, PayloadShape.SINGLE_OBJECT, "FEEDING_LOG_PROFILE");
        register(map, "care.record.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "care.record.get", false, true, true, PayloadShape.SINGLE_OBJECT, "CARE_RECORD_PROFILE");
        register(map, "vaccination.record.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "vaccination.record.get", false, true, true, PayloadShape.SINGLE_OBJECT, "VACCINATION_RECORD_PROFILE");
        register(map, "work.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "work.get", false, true, true, PayloadShape.SINGLE_OBJECT, "WORK_PROFILE");
        register(map, "work.availability", true, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "stock.list", false, true, true, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "stock.get", false, true, true, PayloadShape.SINGLE_OBJECT, "STOCK_ITEM_PROFILE");
        register(map, "stock.ledger", true, true, true, PayloadShape.PAGED_ITEMS, "STOCK_LEDGER_PAGE");

        // Narrow MCP lookups for resolving proposal arguments; not exposed to Agent planning.
        register(map, "feed.type.list", false, false, true, PayloadShape.PAGED_ITEMS, "FEED_TYPE_LOOKUP");
        register(map, "work.assignee.list", true, false, true, PayloadShape.PAGED_ITEMS, "WORK_ASSIGNEE_LOOKUP");

        // Shared Agent + MCP reporting / FCR reads (6)
        register(map, "herd.report", true, true, true, PayloadShape.COMPOSITE_REPORT, "BOUNDED_REPORT");
        register(map, "feeding.report", true, true, true, PayloadShape.COMPOSITE_REPORT, "BOUNDED_REPORT");
        register(map, "health.report", true, true, true, PayloadShape.COMPOSITE_REPORT, "BOUNDED_REPORT");
        register(map, "growth.report", true, true, true, PayloadShape.COMPOSITE_REPORT, "BOUNDED_REPORT");
        register(map, "fcr.summary", false, true, true, PayloadShape.SINGLE_OBJECT, "FCR_SUMMARY");
        register(map, "fattening.summary", true, true, true, PayloadShape.COMPOSITE_REPORT, "FATTENING_SUMMARY");

        // Agent-only notifications, clinical & financial reads (11)
        register(map, "notifications.list", false, true, false, PayloadShape.PAGED_ITEMS, "NOTIFICATION_PAGE");
        register(map, "finance.summary", true, true, false, PayloadShape.SINGLE_OBJECT, "FINANCE_SUMMARY");
        register(map, "expense.list", false, true, false, PayloadShape.PAGED_ITEMS, "EXPENSE_PAGE");
        register(map, "expense.get", false, true, false, PayloadShape.SINGLE_OBJECT, "EXPENSE_RECORD");
        register(map, "sale.plan.list", true, true, false, PayloadShape.PAGED_ITEMS, "SALE_PLAN_PAGE");
        register(map, "sale.plan.get", true, true, false, PayloadShape.COMPOSITE_REPORT, "SALE_PLAN_DETAIL");
        register(map, "health.record.list", false, true, false, PayloadShape.PAGED_ITEMS, "HEALTH_RECORD_PAGE");
        register(map, "health.case.list", true, true, false, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "review.queue", true, true, false, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "field.request.list", false, true, false, PayloadShape.PAGED_ITEMS, "BOUNDED_PAGE");
        register(map, "health.record.get", false, true, false, PayloadShape.SINGLE_OBJECT, "HEALTH_RECORD_DETAIL");
        register(map, "diagnosis.history", false, true, false, PayloadShape.PAGED_ITEMS, "DIAGNOSIS_HISTORY_PAGE");
        register(map, "sale.transaction.list", true, true, false, PayloadShape.PAGED_ITEMS, "SALE_TRANSACTION_PAGE");
        register(map, "sale.transaction.get", true, true, false, PayloadShape.SINGLE_OBJECT, "SALE_TRANSACTION_DETAIL");

        return Collections.unmodifiableMap(map);
    }

    private static void register(Map<String, Descriptor> map, String toolName, boolean ownerOnly,
                                 boolean agentExposed, boolean mcpExposed,
                                 PayloadShape payloadShape, String reviewedSchemaName) {
        Descriptor descriptor = new Descriptor(toolName, ownerOnly, agentExposed, mcpExposed,
                payloadShape, ProjectionMode.FIELD_WHITELIST, reviewedSchemaName);
        if (map.putIfAbsent(toolName, descriptor) != null) {
            throw new IllegalStateException("Duplicate read tool descriptor: " + toolName);
        }
    }

    public static Optional<Descriptor> find(String toolName) {
        return toolName == null ? Optional.empty() : Optional.ofNullable(DESCRIPTORS.get(toolName));
    }

    public static Descriptor requireKnown(String toolName) {
        Descriptor descriptor = toolName == null ? null : DESCRIPTORS.get(toolName);
        if (descriptor == null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return descriptor;
    }

    public static boolean isKnownReadTool(String toolName) {
        return toolName != null && DESCRIPTORS.containsKey(toolName);
    }

    public static boolean isAgentReadTool(String toolName) {
        Descriptor descriptor = toolName == null ? null : DESCRIPTORS.get(toolName);
        return descriptor != null && descriptor.agentExposed();
    }

    public static boolean isMcpReadTool(String toolName) {
        Descriptor descriptor = toolName == null ? null : DESCRIPTORS.get(toolName);
        return descriptor != null && descriptor.mcpExposed();
    }

    public static boolean isOwnerOnly(String toolName) {
        Descriptor descriptor = toolName == null ? null : DESCRIPTORS.get(toolName);
        return descriptor == null || descriptor.ownerOnly();
    }

    public static Map<String, Descriptor> all() {
        return DESCRIPTORS;
    }

    public static Set<String> allToolNames() {
        return DESCRIPTORS.keySet();
    }

    public static Set<String> agentToolNames() {
        return DESCRIPTORS.values().stream()
                .filter(Descriptor::agentExposed)
                .map(Descriptor::toolName)
                .collect(Collectors.toUnmodifiableSet());
    }

    public static Set<String> mcpToolNames() {
        return DESCRIPTORS.values().stream()
                .filter(Descriptor::mcpExposed)
                .map(Descriptor::toolName)
                .collect(Collectors.toUnmodifiableSet());
    }
}
