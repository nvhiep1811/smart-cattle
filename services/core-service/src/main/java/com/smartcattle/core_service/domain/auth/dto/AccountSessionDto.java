package com.smartcattle.core_service.domain.auth.dto;

import java.time.Instant;
import java.util.UUID;

/** One signed-in device of the caller's own account. {@code id} is the session (refresh family), never a token. */
public record AccountSessionDto(
        UUID id,
        String userAgent,
        String ipPrefix,
        Instant signedInAt,
        Instant lastUsedAt,
        boolean current) {}
