package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Extension port for P6 AI Add-on lot fallback consumption (keeps P5 decoupled and single-source per operation). */
public interface AiAddonFallbackAllocator {
    /** Returns total remaining valid add-on balance for (owner, meter) at the given instant. */
    long remainingBalance(UUID ownerId, AiMeter meter, Instant now);

    /** Attempts to reserve 1 credit from the earliest-expiring valid lot. Returns lotId if reserved. */
    Optional<UUID> tryReserveOne(UUID operationId, UUID ownerId, AiMeter meter, Instant now);

    /** Commits a previously reserved add-on lot credit on operation success. */
    void commitIfAddon(UUID operationId, Instant now);

    /** Releases a previously reserved add-on lot credit on known failure or expiry. */
    void releaseIfAddon(UUID operationId, Instant now);
}
