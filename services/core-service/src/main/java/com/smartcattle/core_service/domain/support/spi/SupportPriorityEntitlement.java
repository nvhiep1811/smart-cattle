package com.smartcattle.core_service.domain.support.spi;

import java.util.UUID;

/** Server-derived subscription priority support capability check (never derived from client request payloads). */
public interface SupportPriorityEntitlement {
    boolean hasPrioritySupport(UUID farmId);
}
