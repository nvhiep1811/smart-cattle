package com.smartcattle.core_service.domain.platform.account;

import java.time.Instant;
import java.util.UUID;

/**
 * One farm an account belongs to, as the platform console lists it: the farm's identity and state, the account's
 * role and membership state there, and the farm's current plan ({@code planName} null when it has no active
 * subscription; {@code subscriptionExpiresAt} null for an open-ended one). No farm business data.
 */
public record PlatformUserFarmView(UUID farmId, String farmName, String farmStatus, String provinceName,
        String countryCode, String role, String membershipStatus, Instant joinedAt, String planName,
        boolean planPaid, Instant subscriptionExpiresAt) { }
