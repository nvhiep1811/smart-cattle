package com.smartcattle.core_service.domain.business_tool.api;

/** Untrusted query input, before identifier/time parsing; contains no actor or authority. */
public record ReadArguments(String toolName, String resourceId, String search, String from, String to,
                            Boolean unreadOnly, String missingField, String cattleCode) {
    public ReadArguments(String toolName, String resourceId, String search, String from, String to,
                         Boolean unreadOnly, String missingField) {
        this(toolName, resourceId, search, from, to, unreadOnly, missingField, null);
    }
}
