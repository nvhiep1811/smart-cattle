package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess.State;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementView;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CapacityUsage;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageReadService;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntitlementReadService {
    private final FarmBillingAccess access;
    private final FarmSubscriptionAccess lifecycle;
    private final EntitlementResolver resolver;
    private final EntitlementUsageRepository usage;
    private final SubscriptionPolicyProperties properties;
    private final AiUsageReadService aiUsage;
    private final Clock aiUsageClock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EntitlementView get(UUID farmId) {
        access.requireSubscriptionRead(farmId);
        Instant at = aiUsageClock.instant();
        State state = lifecycle.resolve(farmId, at);
        if (state == State.PENDING_PAYMENT || state == State.READ_ONLY) {
            return new EntitlementView(null, usage.count(farmId, at), properties.mode(), null, state);
        }
        EffectivePolicy effective;
        CapacityUsage capacity;
        try {
            effective = resolver.resolve(farmId, at);
            var ownerUsage = usage.countForOwner(resolver.ownerOf(farmId), at, null);
            capacity = new CapacityUsage(ownerUsage.activeCattle(), ownerUsage.workerSeats());
        } catch (AppException failure) {
            if (failure.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) throw failure;
            throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        }
        // Keep ledger infrastructure failures distinct from unavailable commercial policy.
        return new EntitlementView(effective, capacity, properties.mode(), aiUsage.get(farmId, at), state);
    }
}
