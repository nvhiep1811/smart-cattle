package com.smartcattle.core_service.domain.platform.farm;

import java.time.Instant;
import java.util.UUID;

/**
 * Platform metadata only; deliberately excludes farm operational data. The owner is the farm's ACTIVE FARM_OWNER
 * membership (null fields when it has none), {@code memberCount} its ACTIVE memberships of any role, and the plan the
 * farm's ACTIVE subscription ({@code planName} null without one; {@code planPaid} when its price is above zero).
 */
public record PlatformFarmView(UUID id, String name, String address, String status,
                               Instant createdAt, long version,
                               String provinceCode, String provinceName, String countryCode,
                               UUID ownerId, String ownerName, String ownerEmail, long memberCount,
                               String planName, boolean planPaid) { }
