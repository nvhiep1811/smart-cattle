package com.smartcattle.core_service.domain.auth.api;

import java.io.Serializable;
import java.util.UUID;

/** Trusted authentication metadata, never a client header or the account's latest generation. */
public record AuthenticationOrigin(UUID userId, long tokenVersion, long generation) implements Serializable {
    public AuthenticationOrigin {
        if (userId == null || tokenVersion < 0 || generation < 0)
            throw new IllegalArgumentException("Invalid authentication origin");
    }
    @Override public String toString() { return "AuthenticationOrigin[REDACTED]"; }
}
