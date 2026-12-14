package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.domain.notifications.dto.NotificationView;
import java.time.LocalDateTime;
import java.time.DateTimeException;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** Localizes server-authored copy only. Historical text and user-authored notes are never translated. */
@Component
@RequiredArgsConstructor
public class NotificationPresentation {
    private static final Set<String> SIMPLE = Set.of("WORK_ASSIGNED", "WORK_COMPLETED", "WORK_REPLAN_REQUIRED",
            "SUPPORT_REPLY", "SUPPORT_STATUS_CHANGED", "SUPPORT_AUTO_CLOSED", "DELEGATED_CREATED",
            "DELEGATED_WITHDRAWN", "DELEGATED_DECIDED", "DELEGATED_SUCCEEDED", "VACCINATION_REVIEW",
            "SUBSCRIPTION_DOWNGRADE_CANCELLED", "SUBSCRIPTION_GRACE_STARTED",
            "SUBSCRIPTION_RETURNED_TO_FREE", "SUBSCRIPTION_OVER_LIMIT");
    private final MessageSource messages;

    public NotificationView present(NotificationView value) {
        return present(value, UiLocale.current());
    }

    /** Storage and queued delivery choose their own explicit presentation locale. */
    public NotificationView present(NotificationView value, Locale locale) {
        if (value.eventCode() == null) return value;
        String key = "notification." + value.eventCode();
        String title, content;
        Map<String, Object> params = value.eventParams();
        try {
            if (SIMPLE.contains(value.eventCode())) {
                title = text(key + ".title", locale); content = text(key + ".content", locale);
            } else switch (value.eventCode()) {
                case "HEALTH_RECORDED" -> {
                    String severity = required(params, "severity");
                    if (!Set.of("MILD", "MODERATE", "SEVERE").contains(severity)) return value;
                    title = text(key + ".title", locale);
                    content = text(key + ".content", locale, text("notification.severity." + severity, locale));
                }
                case "WORK_DUE", "UNASSIGNED_DUE" -> {
                    LocalDateTime at = LocalDateTime.parse(required(params, "scheduledAt"));
                    boolean dateOnly = Boolean.TRUE.equals(params.get("dateOnly"));
                    DateTimeFormatter format = DateTimeFormatter.ofPattern(dateOnly ? "dd/MM/yyyy" : "dd/MM/yyyy HH:mm", locale);
                    title = text(key + ".title", locale);
                    content = text("notification.schedule." + (dateOnly ? "date" : "time"), locale, at.format(format));
                    if (value.eventCode().equals("UNASSIGNED_DUE")) content += " " + text(key + ".content", locale);
                    if (Boolean.TRUE.equals(params.get("replanRequired"))) content += " " + text("notification.replan", locale);
                }
                case "FIELD_REQUEST_CREATED" -> {
                    String type = required(params, "requestType");
                    if (!Set.of("SUPPLY", "ISOLATION", "CATTLE_MOVE").contains(type)) return value;
                    title = text(key + "." + type + ".title", locale);
                    content = text(key + (Boolean.TRUE.equals(params.get("alreadyMoved")) ? ".moved" : ".content"), locale);
                }
                case "FIELD_REQUEST_DECIDED" -> {
                    String status = required(params, "status");
                    String variant = Set.of("REJECTED", "ASSIGNED").contains(status) ? status : "PROCESSED";
                    title = text(key + "." + variant + ".title", locale);
                    content = "REJECTED".equals(status) && params.get("decisionNote") instanceof String note && !note.isBlank()
                            ? note : text(key + "." + variant + ".content", locale);
                }
                case "LOW_STOCK" -> {
                    String itemName = required(params, "itemName");
                    String onHand = required(params, "onHand");
                    String threshold = required(params, "threshold");
                    String unit = required(params, "unit");
                    title = text(key + ".title", locale);
                    content = text(key + ".content", locale, itemName, onHand, threshold, unit);
                }
                case "SUBSCRIPTION_UPGRADED", "SUBSCRIPTION_DOWNGRADE_SCHEDULED" -> {
                    title = text(key + ".title", locale);
                    Object cows = params.get("cows");
                    content = cows != null
                            ? text(key + ".content", locale, required(params, "planName"), cows)
                            : text(key + ".fixed.content", locale, required(params, "planName"));
                }
                case "SUBSCRIPTION_EXPIRY_REMINDER" -> {
                    title = text(key + ".title", locale);
                    content = text(key + ".content", locale, required(params, "planName"), params.get("days"));
                    if (params.get("nextPlanName") instanceof String name && params.get("nextPriceVnd") instanceof Number price) {
                        Object nextCows = params.get("nextCows");
                        content += " " + (nextCows != null
                                ? text(key + ".scheduled", locale, name, nextCows, price)
                                : text(key + ".scheduled.fixed", locale, name, price));
                    }
                }
                default -> { return value; }
            }
        } catch (IllegalArgumentException | DateTimeException invalidMetadata) {
            // Legacy/future event versions remain readable rather than guessed from their title.
            return value;
        }
        return new NotificationView(value.id(), value.farmId(), value.type(), title, content, value.priority(),
                value.sentAt(), value.readAt(), value.relatedResourceType(), value.relatedResourceId(), value.eventCode(), value.eventParams());
    }

    private String text(String key, Locale locale, Object... params) { return messages.getMessage(key, params, locale); }
    private static String required(Map<String, Object> values, String name) {
        if (values.get(name) instanceof String text) return text;
        throw new IllegalArgumentException("Missing notification parameter");
    }
}
