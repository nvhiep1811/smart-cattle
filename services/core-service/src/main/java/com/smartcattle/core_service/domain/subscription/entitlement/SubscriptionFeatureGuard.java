package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionSharedCapsRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Commercial checks do not grant tenant access. Authorize first; never hold a farm lock across AI I/O. */
@Service
public class SubscriptionFeatureGuard {
    private final SubscriptionPolicyProperties properties;
    private final EntitlementResolver resolver;
    private final EntitlementUsageRepository usage;
    private final JdbcTemplate jdbc;
    private final MeterRegistry metrics;
    private final SubscriptionSharedCapsRepository sharedCaps;

    @Autowired
    public SubscriptionFeatureGuard(
            SubscriptionPolicyProperties properties,
            EntitlementResolver resolver,
            EntitlementUsageRepository usage,
            JdbcTemplate jdbc,
            MeterRegistry metrics,
            SubscriptionSharedCapsRepository sharedCaps) {
        this.properties = properties;
        this.resolver = resolver;
        this.usage = usage;
        this.jdbc = jdbc;
        this.metrics = metrics;
        this.sharedCaps = sharedCaps;
    }

    public SubscriptionFeatureGuard(
            SubscriptionPolicyProperties properties,
            EntitlementResolver resolver,
            EntitlementUsageRepository usage,
            JdbcTemplate jdbc,
            MeterRegistry metrics) {
        this(properties, resolver, usage, jdbc, metrics, null);
    }

    public void requireCapability(UUID farm, Capability capability) {
        if (farm == null || capability == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (properties.mode() == EnforcementMode.OFF) return;
        EffectivePolicy effective = policy(farm, Instant.now(), capability.name());
        if (effective == null) return;
        var entitlementPolicy = effective.snapshot().policy();
        if (!entitlementPolicy.capabilities().contains(capability)) {
            deny(ErrorCode.FEATURE_NOT_INCLUDED, capability.name());
        } else if (entitlementPolicy.schemaVersion() < 4
                && (capability == Capability.FCR_REPORT || capability == Capability.LOT_PROFIT)
                && effective.expiresAt() == null && usage.countForOwner(resolver.ownerOf(farm), Instant.now(), null)
                        .exceeds(entitlementPolicy.limits())) {
            deny(ErrorCode.FEATURE_NOT_INCLUDED, capability.name());
        }
    }

    /** Farm serialization and the actual increment belong to the same caller transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireIncrease(UUID farm, Capacity capacity, long delta) {
        requireIncrease(farm, capacity, delta, null);
    }

    void requireIncrease(UUID farm, Capacity capacity, long delta, UUID worker) {
        if (farm == null || capacity == null || delta < 0) throw new AppException(ErrorCode.INVALID_INPUT);
        if (delta == 0 || properties.mode() == EnforcementMode.OFF) return;
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
        Instant at = Instant.now();
        EffectivePolicy effective = policy(farm, at, capacity.name());
        if (effective == null) return;
        UUID owner = resolver.ownerOf(farm);
        usage.lockOwner(owner);
        at = Instant.now();
        effective = policy(farm, at, capacity.name());
        if (effective == null) return;
        var entitlementPolicy = effective.snapshot().policy();
        var limits = entitlementPolicy.limits();
        boolean isFixedV4 = entitlementPolicy.schemaVersion() == 4;
        Long limit;
        if (isFixedV4) {
            if (sharedCaps == null) {
                deny(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, capacity.name());
                return;
            }
            var caps = sharedCaps.getCurrent();
            limit = switch (capacity) {
                case ACTIVE_CATTLE -> (long) caps.activeCattleCap();
                case WORKER_SEATS -> (long) caps.workerSeatsCap();
                case FARMS -> (long) caps.farmsCap();
            };
        } else {
            limit = switch (capacity) {
                case ACTIVE_CATTLE -> limits.activeCattle();
                case WORKER_SEATS -> limits.workerSeats();
                case FARMS -> limits.farms();
            };
        }
        if (limit == null) return; // Explicit unlimited, never missing-policy fallback.
        var current = usage.countForOwner(owner, at, worker);
        if (capacity == Capacity.WORKER_SEATS && current.workerCounted()) return;
        // Decoupled v4 caps never cross-lock other resources when one resource is over cap.
        if (!isFixedV4 && effective.expiresAt() == null && current.exceeds(limits)) {
            deny(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED, capacity.name());
            return;
        }
        long used = switch (capacity) {
            case ACTIVE_CATTLE -> current.activeCattle();
            case WORKER_SEATS -> current.workerSeats();
            case FARMS -> current.farms();
        };
        requireAvailable(used, delta, limit, capacity);
    }

    private void requireAvailable(long used, long delta, long limit, Capacity capacity) {
        // Subtract only after checking overage; adding delta could overflow Long.MAX_VALUE.
        if (used > limit || delta > limit - used) deny(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED, capacity.name());
    }

    private EffectivePolicy policy(UUID farm, Instant at, String target) {
        try {
            EffectivePolicy effective = resolver.resolve(farm, at);
            if (effective.state() != PolicyState.EXPLICIT || !EntitlementResolver.usesOwnerTerm(effective)) {
                deny(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, target);
                return null;
            }
            return effective;
        } catch (AppException failure) {
            if (failure.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE
                    && failure.getErrorCode() != ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE) throw failure;
            deny(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, target);
            return null;
        }
    }

    private void deny(ErrorCode reason, String target) {
        if (properties.mode() == EnforcementMode.ENFORCE) throw new AppException(reason);
        metrics.counter("smartcattle.subscription.would_deny", "reason", reason.name(), "target", target).increment();
    }
}
