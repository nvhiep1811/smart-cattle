package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.util.Objects;

/** Compares actual machine-readable rights. Price, name and descriptive features are not rights. */
final class UpgradePolicyComparison {
    enum Relation { UPGRADE, DOWNGRADE, EQUIVALENT, INCOMPARABLE }
    private final EntitlementPolicyCodec codec;

    UpgradePolicyComparison(EntitlementPolicyCodec codec) {
        this.codec = Objects.requireNonNull(codec);
    }

    Relation compare(EntitlementPolicy current, EntitlementPolicy target) {
        codec.validate(current);
        codec.validate(target);
        boolean better = !current.capabilities().containsAll(target.capabilities());
        boolean worse = !target.capabilities().containsAll(current.capabilities());
        int[] dimensions = {
                limit(current.limits().activeCattle(), target.limits().activeCattle()),
                limit(current.limits().workerSeats(), target.limits().workerSeats()),
                limit(monthly(current, Capability.AI_AGENT), monthly(target, Capability.AI_AGENT)),
                limit(monthly(current, Capability.AI_VISION), monthly(target, Capability.AI_VISION))
        };
        for (int direction : dimensions) {
            better |= direction > 0;
            worse |= direction < 0;
        }
        if (better && worse) return Relation.INCOMPARABLE;
        if (better) return Relation.UPGRADE;
        if (worse) return Relation.DOWNGRADE;
        return Relation.EQUIVALENT;
    }

    private static int limit(Long current, Long target) {
        if (current == null) return target == null ? 0 : -1;
        return target == null ? 1 : Long.compare(target, current);
    }

    private static Long monthly(EntitlementPolicy policy, Capability capability) {
        if (!policy.capabilities().contains(capability)) return 0L;
        // Existing v1 purchased finite terms are unmetered, not zero-quota or missing rights.
        if (policy.schemaVersion() == 1) return null;
        return capability == Capability.AI_AGENT ? policy.limits().aiAgentMonthly() : policy.limits().aiVisionMonthly();
    }
}
