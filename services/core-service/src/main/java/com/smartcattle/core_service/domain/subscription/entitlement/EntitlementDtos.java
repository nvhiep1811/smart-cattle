package com.smartcattle.core_service.domain.subscription.entitlement;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsageView;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess.State;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class EntitlementDtos {
    private EntitlementDtos() {}

    public enum Capability { AI_AGENT, AI_VISION, FCR_REPORT, LOT_PROFIT, SUPPORT_PRIORITY }
    public enum Capacity { ACTIVE_CATTLE, WORKER_SEATS, FARMS }
    public enum PolicyState { EXPLICIT, LEGACY_COMPAT, UNCONFIGURED }
    public enum EnforcementMode { OFF, OBSERVE, ENFORCE }
    public record PolicyLimits(
            Long activeCattle,
            Long workerSeats,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long aiAgentMonthly,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long aiVisionMonthly,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long farms,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long aiAgentWindowLimit,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long aiVisionWindowLimit,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer aiWindowHours) {
        public PolicyLimits(Long activeCattle, Long workerSeats, Long aiAgentMonthly, Long aiVisionMonthly, Long farms) {
            this(activeCattle, workerSeats, aiAgentMonthly, aiVisionMonthly, farms, null, null, null);
        }

        public PolicyLimits(Long activeCattle, Long workerSeats, Long aiAgentMonthly, Long aiVisionMonthly) {
            this(activeCattle, workerSeats, aiAgentMonthly, aiVisionMonthly, null, null, null, null);
        }

        public PolicyLimits(Long activeCattle, Long workerSeats) {
            this(activeCattle, workerSeats, null, null, null, null, null, null);
        }

        public static PolicyLimits windowLimits(long aiAgentWindowLimit, long aiVisionWindowLimit, int aiWindowHours) {
            return new PolicyLimits(null, null, null, null, null, aiAgentWindowLimit, aiVisionWindowLimit, aiWindowHours);
        }
    }
    public record EntitlementPolicy(int schemaVersion, Set<Capability> capabilities, PolicyLimits limits) {
        public EntitlementPolicy {
            if (capabilities != null) capabilities = Collections.unmodifiableSet(new HashSet<>(capabilities));
        }
    }
    public record PolicySnapshot(UUID planId, long policyRevision, EntitlementPolicy policy) {}
    public record EffectivePolicy(UUID farmId, UUID planId, PolicyState state,
            PolicySnapshot snapshot, Instant effectiveAt, Instant expiresAt) {}
    public record CapacityUsage(long activeCattle, long workerSeats) {}
    public record PolicyUpdate(long expectedVersion, EntitlementPolicy policy) {}
    public record PlanPolicyView(UUID planId, long planVersion, long policyRevision,
            PolicyState state, EntitlementPolicy policy) {}
    public record EntitlementView(EffectivePolicy effective, CapacityUsage usage, EnforcementMode mode,
                                  AiUsageView aiUsage, State accessState) {}
    public record CoverageIssue(UUID farmId, UUID orderId, String reason) {}
    public record LegacyCoverageReport(Instant cutoff, long termCount, long dispatchedOrderCount,
            List<CoverageIssue> blockers) {}
    public record ReadinessReport(boolean ready, List<CoverageIssue> blockers) {}
}
