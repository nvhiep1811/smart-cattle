package com.smartcattle.core_service.domain.platform.account;

import java.time.Instant;
import java.util.UUID;

/**
 * Platform metadata only: deliberately excludes credentials, sessions and farm data. {@code ownedFarms} and
 * {@code workerFarms} count the account's ACTIVE memberships as FARM_OWNER and FIELD_WORKER; {@code lastSeenAt} is
 * the last authenticated request recorded for it (null before any).
 */
public record PlatformAccountView(UUID id, String username, String email, String displayName,
        String platformRole, boolean enabled, long version, Instant createdAt,
        long ownedFarms, long workerFarms, Instant lastSeenAt) { }
