package com.smartcattle.core_service.domain.farm.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Subscription-owned reservation/enablement policy, preserving Farm's current lock and transaction boundaries. */
public interface WorkerCapacity {
    void requireIncrease(UUID farm, long delta);
    default void requireIncrease(UUID farm, long delta, UUID worker) {
        requireIncrease(farm, delta);
    }
    void requireReactivation(UUID farm, UUID membership, Instant at);
    List<UUID> lockAccountFarms(UUID user, UUID requiredFarm);
    void requireAccountEnable(UUID farm, UUID user, Instant at);
}
