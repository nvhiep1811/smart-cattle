package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.farm.spi.WorkerCapacity;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Keeps effective-policy checks and worker-seat eligibility with their existing Subscription owner. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SubscriptionWorkerCapacity implements WorkerCapacity {
    private final EntitlementUsageRepository usage;
    private final SubscriptionFeatureGuard features;
    private final FarmSubscriptionAccess lifecycle;

    @Override
    public void requireIncrease(UUID farm, long delta) {
        requireIncrease(farm, delta, null);
    }

    @Override
    public void requireIncrease(UUID farm, long delta, UUID worker) {
        if (delta > 0) lifecycle.requireWriteAdmission(farm);
        features.requireIncrease(farm, Capacity.WORKER_SEATS, delta, worker);
    }

    @Override
    public void requireReactivation(UUID farm, UUID membership, Instant at) {
        if (usage.hasWorkerSeatPotential(farm, membership, at)) {
            requireIncrease(farm, 1, usage.workerForMembership(farm, membership).orElse(null));
        }
    }

    @Override
    public List<UUID> lockAccountFarms(UUID user, UUID requiredFarm) {
        return usage.lockWorkerFarms(user, requiredFarm);
    }

    @Override
    public void requireAccountEnable(UUID farm, UUID user, Instant at) {
        requireIncrease(farm, usage.workerSeatIncreaseOnAccountEnable(farm, user, at), user);
    }
}
