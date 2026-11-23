package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy.Descriptor;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy.PayloadShape;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Safe, deterministic READ summary formatter and conservative role-filtered action hint mapper. */
@Component
public final class AgentReadPresentation {
    /** Stored for a READ answer composed from the tool's values: its text is kept as written, never re-formatted. */
    public static final int COMPOSED_VERSION = 1000;
    static final int CURRENT_VERSION = 1;
    private static final int MAX_CONTENT_LENGTH = 2000;
    private static final int MAX_LABEL_LENGTH = 64;
    private static final List<String> SAFE_DISPLAY_LABELS = List.of("code", "name", "itemName", "title", "vaccineName");
    private static final List<String> TRUNCATION_FLAGS = List.of(
            "byBarnTruncated", "byProductionBatchTruncated", "byFeedTypeTruncated",
            "truncated", "measurementsTruncated", "observationsTruncated");
    private static final MessageSource DEFAULT_BUNDLE = defaultBundle();

    private final MessageSource messages;
    private final BusinessReadProjection projection;
    private final JsonMapper json;

    public AgentReadPresentation(MessageSource messages, BusinessReadProjection projection) {
        this(messages, projection, JsonMapper.builder().build());
    }

    @Autowired
    public AgentReadPresentation(ObjectProvider<MessageSource> provider,
                                 BusinessReadProjection projection,
                                 JsonMapper json) {
        this(provider.getIfAvailable(() -> DEFAULT_BUNDLE), projection, json);
    }

    private AgentReadPresentation(MessageSource messages, BusinessReadProjection projection, JsonMapper json) {
        this.messages = Objects.requireNonNull(messages);
        this.projection = Objects.requireNonNull(projection);
        this.json = Objects.requireNonNull(json);
    }

    public String format(Result projected, Locale locale) {
        Locale resolved = UiLocale.bundleLocale(locale);
        if (projected == null || projected.toolName() == null) {
            return text("agent.reply.read", resolved);
        }
        Result safe = projected.data() == null ? projected : projection.project(projected);
        if (safe.data() == null) {
            return text("agent.reply.read", resolved);
        }
        JsonNode data = json.valueToTree(safe.data());
        if (data == null || data.isNull() || data.isMissingNode()) {
            return text("agent.reply.read", resolved);
        }
        String toolName = safe.toolName();
        String defaultLabel = text("agent.read.tool.default", resolved);
        String toolLabel = textWithFallback("agent.read.tool." + toolName, resolved, defaultLabel);
        PayloadShape shape = ReadToolAccessPolicy.find(toolName)
                .map(Descriptor::payloadShape)
                .orElseGet(() -> inferShape(data));

        String formatted = switch (shape) {
            case PAGED_ITEMS -> formatList(data, toolLabel, resolved);
            case COMPOSITE_REPORT -> formatReport(data, toolName, toolLabel, resolved);
            case SINGLE_OBJECT -> formatSingle(data, toolLabel, resolved);
        };
        return formatted.length() <= MAX_CONTENT_LENGTH
                ? formatted
                : formatted.substring(0, MAX_CONTENT_LENGTH);
    }

    String suggestTool(String readToolName, boolean owner) {
        if (readToolName == null) {
            return null;
        }
        String candidate = switch (readToolName) {
            case "cattle.growth", "growth.report" -> "growth_record.create";
            case "cattle.get", "cattle.list" -> owner ? "care_schedule.create" : "care_record.create";
            case "barn.get", "barn.list" -> "care_schedule.create";
            case "care.schedule.get", "care.schedule.list", "care.record.get", "care.record.list" -> "care_record.create";
            case "feeding.schedule.get", "feeding.schedule.list",
                    "feeding.log.get", "feeding.log.list", "feeding.report" -> "feeding_log.create";
            case "vaccination.schedule.get", "vaccination.schedule.list",
                    "vaccination.record.get", "vaccination.record.list" -> "vaccination_record.create";
            case "work.get", "work.list", "work.availability" -> "work_task.create";
            case "sale.plan.get", "sale.plan.list" -> "sale_plan.create";
            default -> null;
        };
        if (candidate == null || !AgentProposalToolRoles.toolsFor(owner).contains(candidate)) {
            return null;
        }
        return candidate;
    }

    private String formatList(JsonNode data, String toolLabel, Locale locale) {
        JsonNode items = data.path("items");
        int shown = items.isArray() ? items.size() : 0;
        JsonNode totalNode = data.path("page").path("totalElements");
        long total = totalNode.isNumber() ? totalNode.asLong() : shown;
        if (shown == 0) {
            return text("agent.read.summary.list.empty", locale, toolLabel);
        }
        return text("agent.read.summary.list", locale, toolLabel, shown, total);
    }

    private String formatReport(JsonNode data, String toolName, String toolLabel, Locale locale) {
        boolean truncated = TRUNCATION_FLAGS.stream()
                .anyMatch(flag -> data.path(flag).isBoolean() && data.path(flag).booleanValue());
        if (truncated) {
            return text("agent.read.summary.report.truncated", locale, toolLabel);
        }
        if ("sale.plan.get".equals(toolName)) {
            String safeName = sanitizeLabel(data.path("name"));
            if (safeName != null) {
                return text("agent.read.summary.item.named", locale, toolLabel, safeName);
            }
        }
        return text("agent.read.summary.report", locale, toolLabel);
    }

    private String formatSingle(JsonNode data, String toolLabel, Locale locale) {
        for (String field : SAFE_DISPLAY_LABELS) {
            String safeLabel = sanitizeLabel(data.path(field));
            if (safeLabel != null) {
                return text("agent.read.summary.item.named", locale, toolLabel, safeLabel);
            }
        }
        return text("agent.read.summary.item", locale, toolLabel);
    }

    private static PayloadShape inferShape(JsonNode data) {
        if (data.has("items") && data.path("items").isArray()) {
            return PayloadShape.PAGED_ITEMS;
        }
        return PayloadShape.SINGLE_OBJECT;
    }

    private static String sanitizeLabel(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        String raw = node.asString();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= 0x20 && ch != 0x7F) {
                cleaned.append(ch);
            }
        }
        String trimmed = cleaned.toString().strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= MAX_LABEL_LENGTH ? trimmed : trimmed.substring(0, MAX_LABEL_LENGTH);
    }

    private String text(String key, Locale locale, Object... arguments) {
        String resolved = messages.getMessage(key, arguments, null, locale);
        return resolved != null ? resolved : DEFAULT_BUNDLE.getMessage(key, arguments, locale);
    }

    private String textWithFallback(String key, Locale locale, String defaultValue) {
        String resolved = messages.getMessage(key, null, null, locale);
        if (resolved != null) {
            return resolved;
        }
        resolved = DEFAULT_BUNDLE.getMessage(key, null, null, locale);
        return resolved != null ? resolved : defaultValue;
    }

    private static MessageSource defaultBundle() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }
}
