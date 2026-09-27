package com.smartcattle.core_service.domain.platform.farm;

import java.time.Instant;
import java.util.UUID;

/** Platform metadata only; deliberately excludes farm operational data. */
public record PlatformFarmView(UUID id, String name, String address, String status,
                               Instant createdAt, long version,
                               String provinceCode, String provinceName, String countryCode) { }
