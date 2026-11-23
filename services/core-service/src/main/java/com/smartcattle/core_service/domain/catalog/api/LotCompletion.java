package com.smartcattle.core_service.domain.catalog.api;

import java.util.UUID;

/** A lot ends by itself once its last cow is sold or exited. Caller holds the farm lock. */
public interface LotCompletion {
    /** Completes the running lot when no active cow is left in it; true when this call ended it. */
    boolean completeIfEmpty(UUID farm, UUID lot, UUID actor);
}
