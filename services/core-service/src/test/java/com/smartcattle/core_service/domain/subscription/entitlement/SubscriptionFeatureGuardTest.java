package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository.OwnerUsage;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Arithmetic/mode boundary only; SQL, authorization, rollback and serialization are integration tested. */
class SubscriptionFeatureGuardTest {
    private final UUID farm = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID plan = UUID.randomUUID();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final EntitlementResolver resolver = mock(EntitlementResolver.class);
    private final EntitlementUsageRepository usage = mock(EntitlementUsageRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @AfterEach void closeMetrics() { metrics.close(); }

    @Test void negativeDeltaIsRejectedEvenWhenDisabled() {
        assertError(() -> guard(EnforcementMode.OFF).requireIncrease(farm, Capacity.ACTIVE_CATTLE, -1), ErrorCode.INVALID_INPUT);
    }

    @Test void neutralOperationRemainsAllowedWhenOverQuotaOrPolicyUnavailable() {
        policy(0L, 5, Set.of());
        assertThatCode(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 0)).doesNotThrowAnyException();
        when(resolver.resolve(eq(farm), any())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        assertThatCode(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 0)).doesNotThrowAnyException();
    }

    @Test void maximumQuotaDoesNotOverflowWhenDeltaIsTooLarge() {
        policy(Long.MAX_VALUE, 1, Set.of());
        assertError(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, Long.MAX_VALUE),
                ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED);
        assertThatCode(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, Long.MAX_VALUE - 1))
                .doesNotThrowAnyException();
    }

    @Test void nullQuotaIsExplicitUnlimitedButZeroBlocksNewCapacity() {
        policy(null, 50, Set.of());
        assertThatCode(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, Long.MAX_VALUE))
                .doesNotThrowAnyException();
        policy(0L, 0, Set.of());
        assertError(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 1), ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED);
    }

    @Test void workerLimitIsNotConfusedWithCattleLimit() {
        policy(100L, 0, Set.of());
        when(usage.countForOwner(eq(owner), any(), isNull())).thenReturn(new OwnerUsage(0, 10, 1, false));
        assertError(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.WORKER_SEATS, 1), ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED);
    }

    @Test void offAndObserveDoNotBlockCommercialCapacity() {
        policy(0L, 100, Set.of());
        assertThatCode(() -> guard(EnforcementMode.OFF).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 1)).doesNotThrowAnyException();
        assertThatCode(() -> guard(EnforcementMode.OBSERVE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 1)).doesNotThrowAnyException();
        assertThat(metrics.get("smartcattle.subscription.would_deny").tag("reason", "SUBSCRIPTION_LIMIT_EXCEEDED").counter().count()).isEqualTo(1);
    }

    @Test void missingPolicyIsNotUnlimitedAndObserveCountsWithoutBlocking() {
        when(resolver.resolve(eq(farm), any())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        assertError(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 1), ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        assertThatCode(() -> guard(EnforcementMode.OBSERVE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, 1)).doesNotThrowAnyException();
        assertThat(metrics.get("smartcattle.subscription.would_deny").tag("reason", "SUBSCRIPTION_POLICY_UNAVAILABLE").counter().count()).isEqualTo(1);
    }

    @Test void missingCapabilityDeniesNewWorkButIncludedCapabilityAllowsIt() {
        policy(5L, 0, Set.of(Capability.AI_AGENT));
        assertError(() -> guard(EnforcementMode.ENFORCE).requireCapability(farm, Capability.AI_VISION), ErrorCode.FEATURE_NOT_INCLUDED);
        assertThatCode(() -> guard(EnforcementMode.ENFORCE).requireCapability(farm, Capability.AI_AGENT)).doesNotThrowAnyException();
    }

    @Test void unavailableCapabilityPolicyFailsClosed() {
        when(resolver.resolve(eq(farm), any())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        assertError(() -> guard(EnforcementMode.ENFORCE).requireCapability(farm, Capability.AI_AGENT), ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
    }

    @Test void capabilityModesRemainNonblockingAndAggregateWithoutIdentifiers() {
        policy(5L, 0, Set.of());
        assertThatCode(() -> guard(EnforcementMode.OFF).requireCapability(farm, Capability.AI_AGENT)).doesNotThrowAnyException();
        assertThatCode(() -> guard(EnforcementMode.OBSERVE).requireCapability(farm, Capability.AI_VISION)).doesNotThrowAnyException();
        var denied = metrics.find("smartcattle.subscription.would_deny").tag("reason", "FEATURE_NOT_INCLUDED").tag("target", "AI_VISION").counter();
        assertThat(denied).as("bounded would-deny capability counter").isNotNull();
        assertThat(denied.count()).isEqualTo(1);
        assertThat(metrics.getMeters().getFirst().getId().getTags()).hasSize(2);
    }

    @Test void capabilityRequiresNonNullTenantAndRegistryIdentifier() {
        assertError(() -> guard(EnforcementMode.OFF).requireCapability(null, Capability.AI_AGENT), ErrorCode.INVALID_INPUT);
        assertError(() -> guard(EnforcementMode.OFF).requireCapability(farm, null), ErrorCode.INVALID_INPUT);
    }

    @Test void obsoleteCoverageCannotGrantOwnerRights() {
        when(resolver.resolve(eq(farm), any())).thenReturn(new EffectivePolicy(farm, plan, PolicyState.LEGACY_COMPAT, null, null, null));
        assertError(() -> guard(EnforcementMode.ENFORCE).requireCapability(farm, Capability.AI_VISION), ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        assertError(() -> guard(EnforcementMode.ENFORCE).requireIncrease(farm, Capacity.ACTIVE_CATTLE, Long.MAX_VALUE), ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
    }

    private SubscriptionFeatureGuard guard(EnforcementMode mode) {
        return new SubscriptionFeatureGuard(new SubscriptionPolicyProperties(mode), resolver, usage, jdbc, metrics);
    }

    private void policy(Long limit, long used, Set<Capability> capabilities) {
        when(resolver.resolve(eq(farm), any())).thenReturn(new EffectivePolicy(farm, plan, PolicyState.EXPLICIT,
                new PolicySnapshot(plan, 1, new EntitlementPolicy(3, capabilities, new PolicyLimits(limit, 10L, 0L, 0L, 3L))), null, null));
        when(resolver.ownerOf(farm)).thenReturn(owner);
        when(usage.countForOwner(eq(owner), any(), isNull())).thenReturn(new OwnerUsage(used, 0, 1, false));
    }

    private void assertError(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
