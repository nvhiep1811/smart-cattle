package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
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
    private final TenantAccessPolicy access;
    private final EntitlementResolver resolver;
    private final EntitlementUsageRepository usage;
    private final SubscriptionPolicyProperties properties;
    private final AiUsageReadService aiUsage;
    private final Clock aiUsageClock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EntitlementView get(UUID farmId) {
        access.require(farmId, false);
        Instant at = aiUsageClock.instant();
        EffectivePolicy effective;
        CapacityUsage capacity;
        try {
            effective = resolver.resolve(farmId, at);
            capacity = usage.count(farmId, at);
        } catch (AppException failure) {
            if (failure.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) throw failure;
            throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        }
        // Keep ledger infrastructure failures distinct from unavailable commercial policy.
        return new EntitlementView(effective, capacity, properties.mode(), aiUsage.get(farmId, at));
    }
}
