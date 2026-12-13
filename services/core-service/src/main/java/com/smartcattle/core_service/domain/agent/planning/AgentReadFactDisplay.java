package com.smartcattle.core_service.domain.agent.planning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;

final class AgentReadFactDisplay {
    private static final Set<String> DATE_FIELDS = Set.of(
            "date", "startDate", "endDate", "expectedEndDate", "birthDate", "entryDate", "fromDate", "toDate");
    private static final Set<String> TIME_FIELDS = Set.of("time", "scheduledTime", "startTime", "endTime");
    private static final DateTimeFormatter VI_DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT);
    private static final DateTimeFormatter EN_DATE = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH);

    private AgentReadFactDisplay() {}

    static String text(String tool, String field, String value, Locale locale) {
        boolean vi = "vi".equals(locale.getLanguage());
        if (!vi && !"en".equals(locale.getLanguage())) return value;
        if ("cattle.get".equals(tool) || "cattle.list".equals(tool)) {
            if ("status".equals(field)) {
                return switch (value) {
                    case "ACTIVE" -> vi ? "đang nuôi" : "on the farm";
                    case "SOLD" -> vi ? "đã bán" : "sold";
                    case "EXITED" -> vi ? "đã rời trại" : "no longer on the farm";
                    default -> value;
                };
            }
            if ("sex".equals(field)) {
                return switch (value) {
                    case "MALE" -> vi ? "đực" : "male";
                    case "FEMALE" -> vi ? "cái" : "female";
                    default -> value;
                };
            }
        }
        if ("status".equals(field)) {
            if ("production_batch.list".equals(tool) || "production_batch.get".equals(tool)) {
                return switch (value) {
                    case "ACTIVE" -> vi ? "đang nuôi" : "active";
                    case "COMPLETED" -> vi ? "đã kết thúc" : "completed";
                    default -> value;
                };
            }
            if ("barn.list".equals(tool) || "barn.get".equals(tool)) {
                return switch (value) {
                    case "ACTIVE" -> vi ? "đang hoạt động" : "active";
                    case "INACTIVE" -> vi ? "ngừng hoạt động" : "inactive";
                    default -> value;
                };
            }
        }
        DateTimeFormatter date = vi ? VI_DATE : EN_DATE;
        try {
            if (DATE_FIELDS.contains(field)) return LocalDate.parse(value).format(date);
            if (TIME_FIELDS.contains(field)) return time(LocalTime.parse(value));
            if (field.endsWith("At") || "busyUntil".equals(field) || "scheduledFor".equals(field)) {
                try {
                    var zoned = OffsetDateTime.parse(value);
                    String zone = ZoneOffset.UTC.equals(zoned.getOffset()) ? "UTC" : "UTC" + zoned.getOffset().getId();
                    return dateTime(zoned.toLocalDateTime(), date, vi) + " (" + zone + ")";
                } catch (DateTimeParseException notOffset) {
                    return dateTime(LocalDateTime.parse(value), date, vi);
                }
            }
        } catch (DateTimeParseException invalid) {
            // A text field that does not conform to its expected temporal type is not a date to reinterpret.
            return value;
        }
        return value;
    }

    private static String dateTime(LocalDateTime value, DateTimeFormatter date, boolean vi) {
        String clock = time(value.toLocalTime());
        String day = value.toLocalDate().format(date);
        return vi ? clock + " ngày " + day : day + " at " + clock;
    }

    private static String time(LocalTime value) {
        if (value.getSecond() != 0 || value.getNano() != 0) return DateTimeFormatter.ISO_LOCAL_TIME.format(value);
        return DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(value);
    }
}
