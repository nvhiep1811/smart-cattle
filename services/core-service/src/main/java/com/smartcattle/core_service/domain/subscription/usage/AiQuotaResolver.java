package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiQuota;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsagePolicyState;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Uses the effective immutable purchased term, never a replacement catalog policy. */
@Service
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class AiQuotaResolver {
    private final EntitlementResolver entitlements;
    private final EntitlementUsageRepository usage;

    public AiQuotaResolver(EntitlementResolver entitlements) {
        this(entitlements, null);
    }

    public AiQuota resolve(UUID farmId, AiMeter meter, Instant at) {
        if (farmId == null || meter == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var effective = entitlements.resolve(farmId, at);
        var snapshot = effective.snapshot();
        if (effective.state() == PolicyState.EXPLICIT && snapshot != null) {
            int version = snapshot.policy().schemaVersion();
            var limits = snapshot.policy().limits();
            if (version == 4) {
                Long limit = meter == AiMeter.AGENT ? limits.aiAgentWindowLimit() : limits.aiVisionWindowLimit();
                return new AiQuota(AiUsagePolicyState.EXPLICIT, limit, snapshot, effective.expiresAt());
            }
            if (version == 3) {
                Long limit = meter == AiMeter.AGENT ? limits.aiAgentMonthly() : limits.aiVisionMonthly();
                if (usage != null && effective.expiresAt() == null && meter == AiMeter.VISION
                        && usage.countForOwner(entitlements.ownerOf(farmId), at, null).exceeds(limits)) {
                    limit = 0L;
                }
                return new AiQuota(AiUsagePolicyState.EXPLICIT, limit, snapshot, effective.expiresAt());
            }
        }
        return new AiQuota(AiUsagePolicyState.UNCONFIGURED, null, snapshot, null);
    }

    UUID ownerOf(UUID farm) {
        return entitlements.ownerOf(farm);
    }

    static boolean usesOwnerTerm(AiQuota quota) {
        if (quota.snapshot() == null) return false;
        int version = quota.snapshot().policy().schemaVersion();
        return version == 3 || version == 4;
    }

    static boolean isWindowQuota(AiQuota quota) {
        return quota.snapshot() != null && quota.snapshot().policy().schemaVersion() == 4;
    }

    static int windowHours(AiQuota quota) {
        if (!isWindowQuota(quota) || quota.snapshot().policy().limits().aiWindowHours() == null) {
            return 5;
        }
        return quota.snapshot().policy().limits().aiWindowHours();
    }

    /** Farm operation receipts keep their existing v2 metering-only snapshot format (High 03). */
    static AiQuota ledgerQuota(AiQuota quota) {
        if (!usesOwnerTerm(quota)) return quota;
        var source = quota.snapshot();
        var policy = source.policy();
        var capabilities = EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION);
        capabilities.retainAll(policy.capabilities());
        var limits = policy.limits();
        EntitlementPolicy metering = policy.schemaVersion() == 4
                ? new EntitlementPolicy(2, capabilities, new PolicyLimits(null, null,
                        limits.aiAgentWindowLimit(), limits.aiVisionWindowLimit()))
                : new EntitlementPolicy(2, capabilities, new PolicyLimits(limits.activeCattle(),
                        limits.workerSeats(), limits.aiAgentMonthly(), limits.aiVisionMonthly()));
        return new AiQuota(quota.state(), quota.limit(),
                new PolicySnapshot(source.planId(), source.policyRevision(), metering), quota.purchasedCoverageEnd());
    }
}
