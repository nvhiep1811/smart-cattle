package com.smartcattle.core_service.domain.platform.audit;

import java.time.Instant;
import java.util.UUID;

/** Safe platform event metadata; never exposes source audit payloads. */
public record PlatformAuditView(UUID id, String source, UUID targetId, UUID actorId,
                                String action, Instant createdAt) { }
