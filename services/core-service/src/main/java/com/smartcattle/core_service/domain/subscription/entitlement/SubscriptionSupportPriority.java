package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.support.spi.SupportPriorityEntitlement;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class SubscriptionSupportPriority implements SupportPriorityEntitlement {
    private final EntitlementResolver resolver;

    @Override
    public boolean hasPrioritySupport(UUID farmId) {
        if (farmId == null) return false;
        try {
            var effective = resolver.resolve(farmId, Instant.now());
            return effective.state() == PolicyState.EXPLICIT
                    && effective.snapshot() != null
                    && effective.snapshot().policy().capabilities().contains(Capability.SUPPORT_PRIORITY);
        } catch (AppException unavailable) {
            return false;
        }
    }
}
