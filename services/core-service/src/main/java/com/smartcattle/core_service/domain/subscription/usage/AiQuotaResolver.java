package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiQuota;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsagePolicyState;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Uses the effective immutable purchased term, never a replacement catalog policy. */
@Service
@RequiredArgsConstructor
public class AiQuotaResolver {
    private final EntitlementResolver entitlements;

    public AiQuota resolve(UUID farmId, AiMeter meter, Instant at) {
        if (farmId == null || meter == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var effective = entitlements.resolve(farmId, at);
        var snapshot = effective.snapshot();
        if (effective.state() == PolicyState.LEGACY_COMPAT) {
            if (effective.effectiveAt() == null || effective.expiresAt() == null
                    || at.isBefore(effective.effectiveAt()) || !at.isBefore(effective.expiresAt())) {
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Purchased entitlement coverage requires review");
            }
            return new AiQuota(AiUsagePolicyState.LEGACY_UNMETERED, null, snapshot, effective.expiresAt());
        }
        if (effective.state() == PolicyState.EXPLICIT && snapshot != null) {
            var policy = snapshot.policy();
            if (policy.schemaVersion() == 2) {
                Long limit = meter == AiMeter.AGENT ? policy.limits().aiAgentMonthly() : policy.limits().aiVisionMonthly();
                return new AiQuota(AiUsagePolicyState.EXPLICIT, limit, snapshot, effective.expiresAt());
            }
            if (policy.schemaVersion() == 1 && effective.effectiveAt() != null && effective.expiresAt() != null
                    && !at.isBefore(effective.effectiveAt()) && at.isBefore(effective.expiresAt())) {
                return new AiQuota(AiUsagePolicyState.LEGACY_UNMETERED, null, snapshot, effective.expiresAt());
            }
        }
        return new AiQuota(AiUsagePolicyState.UNCONFIGURED, null, snapshot, null);
    }
}
