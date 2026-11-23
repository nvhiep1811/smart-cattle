package com.smartcattle.core_service.domain.business_tool.api;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** Parsed query values; identity and authorization always come from the authenticated caller. */
public record ToolQuery(String toolName, UUID resourceId, String search, Window window, Boolean unreadOnly, String cattleCode) {
    public ToolQuery(String toolName, UUID resourceId, String search, Window window, Boolean unreadOnly) {
        this(toolName, resourceId, search, window, unreadOnly, null);
    }
    public sealed interface Window permits Dates, Times {
        String fromText();
        String toText();
    }
    public record Dates(LocalDate from, LocalDate to) implements Window {
        public String fromText() { return from.toString(); }
        public String toText() { return to.toString(); }
    }
    public record Times(LocalDateTime from, LocalDateTime to) implements Window {
        private static final DateTimeFormatter FORMAT = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
        public String fromText() { return from.format(FORMAT); }
        public String toText() { return to.format(FORMAT); }
    }

    public ReadArguments arguments() {
        return new ReadArguments(toolName, resourceId == null ? null : resourceId.toString(), search,
                window == null ? null : window.fromText(), window == null ? null : window.toText(), unreadOnly, null, cattleCode);
    }
}
