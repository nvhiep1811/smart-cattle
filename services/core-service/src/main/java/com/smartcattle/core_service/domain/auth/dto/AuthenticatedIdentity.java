package com.smartcattle.core_service.domain.auth.dto;

import java.util.UUID;

/** Internal browser identity only: no JPA entity or application credentials. */
public record AuthenticatedIdentity(UUID userId, long tokenVersion) {
    @Override public String toString() { return "AuthenticatedIdentity[REDACTED]"; }
}
