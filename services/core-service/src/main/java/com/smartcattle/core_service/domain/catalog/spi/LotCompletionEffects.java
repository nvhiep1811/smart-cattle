package com.smartcattle.core_service.domain.catalog.spi;

import java.util.UUID;

/** Side effects when an owner completes a running lot directly (e.g., calling off unstarted care work). */
public interface LotCompletionEffects {
    void completed(UUID farm, UUID lot);
}
