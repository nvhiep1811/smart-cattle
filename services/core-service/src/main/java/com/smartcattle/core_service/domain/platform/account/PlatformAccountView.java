package com.smartcattle.core_service.domain.platform.account;

import java.time.Instant;
import java.util.UUID;

/** Platform metadata only: deliberately excludes credentials, sessions and farm data. */
public record PlatformAccountView(UUID id, String username, String email, String displayName,
        String platformRole, boolean enabled, long version, Instant createdAt) { }
