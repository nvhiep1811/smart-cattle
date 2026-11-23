package com.smartcattle.core_service.domain.auth.dto;

import java.util.UUID;

/** Internal browser identity only: no JPA entity or application credentials. */
public record AuthenticatedIdentity(UUID userId, long tokenVersion, long authenticationGeneration) {
    public AuthenticatedIdentity(UUID userId, long tokenVersion) { this(userId, tokenVersion, 0); }
    public AuthenticatedIdentity {
        if (userId == null || tokenVersion < 0 || authenticationGeneration < 0)
            throw new IllegalArgumentException("Invalid authenticated identity");
    }
    /** Portable scalar for the native authorization-service mapper and Spring Session. */
    public String sessionDetails() { return "v2:" + tokenVersion + ":" + authenticationGeneration; }

    public static AuthenticatedIdentity fromSessionDetails(UUID user, Object details) {
        if (!(details instanceof String text)) throw new IllegalArgumentException("Missing browser identity");
        if (text.matches("0|[1-9][0-9]{0,18}")) return new AuthenticatedIdentity(user, Long.parseLong(text), 0);
        if (!text.matches("v2:(0|[1-9][0-9]{0,18}):(0|[1-9][0-9]{0,18})"))
            throw new IllegalArgumentException("Invalid browser identity");
        var values = text.split(":");
        return new AuthenticatedIdentity(user, Long.parseLong(values[1]), Long.parseLong(values[2]));
    }
    @Override public String toString() { return "AuthenticatedIdentity[REDACTED]"; }
}
