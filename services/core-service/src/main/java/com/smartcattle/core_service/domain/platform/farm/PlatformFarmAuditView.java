package com.smartcattle.core_service.domain.platform.farm;

import java.time.Instant;
import java.util.UUID;

public record PlatformFarmAuditView(UUID id, UUID farmId, UUID actorId,
                                    String fromStatus, String toStatus,
                                    long fromVersion, long toVersion, String reason, Instant createdAt) { }
