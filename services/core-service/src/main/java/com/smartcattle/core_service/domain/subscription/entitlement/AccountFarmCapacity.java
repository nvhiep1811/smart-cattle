package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmCapacity;
import com.smartcattle.core_service.domain.subscription.pricing.OwnerPlanCatalog;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionSharedCapsRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class AccountFarmCapacity implements FarmCapacity {
    private final OwnerPlanTermRepository terms;
    private final EntitlementUsageRepository usage;
    private final OwnerPlanCatalog plans;
    private final SubscriptionSharedCapsRepository sharedCaps;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireFarmIncrease(UUID owner) {
        usage.lockOwner(owner);
        Instant at = Instant.now();
        var term = terms.accessAt(owner, at).map(OwnerPlanTermRepository.Access::term)
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE));
        var policy = term.snapshot().policy();
        var limits = policy.limits();
        var used = usage.countForOwner(owner, at, null);
        if (policy.schemaVersion() == 4) {
            long cap = sharedCaps.getCurrent().farmsCap();
            if (used.farms() >= cap) {
                throw new LimitReached(cap, plans.name(term.planId()));
            }
            return;
        }
        Long cap = limits.farms();
        if (cap == null) throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        if (used.farms() >= cap || term.expiresAt() == null && used.exceeds(limits)) {
            throw new LimitReached(cap, plans.name(term.planId()));
        }
    }
}
