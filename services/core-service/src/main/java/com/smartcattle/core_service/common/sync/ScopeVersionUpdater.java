package com.smartcattle.core_service.common.sync;

import java.util.UUID;

/** Advances membership visibility inside the source mutation transaction. */
public interface ScopeVersionUpdater {
    void touch(UUID farmId, UUID membershipId);
}
