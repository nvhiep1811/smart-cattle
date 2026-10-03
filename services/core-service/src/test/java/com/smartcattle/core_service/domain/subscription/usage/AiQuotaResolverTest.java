package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsagePolicyState;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiQuotaResolverTest {
    private final EntitlementResolver entitlements = mock(EntitlementResolver.class);
    private final AiQuotaResolver quotas = new AiQuotaResolver(entitlements);
    private final UUID farm = UUID.randomUUID();
    private final UUID plan = UUID.randomUUID();
    private final Instant at = Instant.parse("2026-10-15T00:00:00Z");
    private final Instant start = Instant.parse("2026-10-01T00:00:00Z");
    private final Instant end = Instant.parse("2026-11-01T00:00:00Z");

    @Test void schemaTwoUsesSeparateExplicitPoolsIncludingZero() {
        var snapshot = snapshot(2);
        effective(PolicyState.EXPLICIT, snapshot, start, end);
        var agent = quotas.resolve(farm, AiMeter.AGENT, at);
        assertThat(agent.state()).isEqualTo(AiUsagePolicyState.EXPLICIT);
        assertThat(agent.limit()).isEqualTo(31);
        assertThat(agent.snapshot()).isEqualTo(snapshot);
        assertThat(agent.purchasedCoverageEnd()).isEqualTo(end);
        assertThat(quotas.resolve(farm, AiMeter.VISION, at).limit()).isZero();
    }

    @Test void purchasedSchemaOneKeepsFiniteUnmeteredBoundary() {
        var snapshot = snapshot(1);
        effective(PolicyState.EXPLICIT, snapshot, start, end);
        var quota = quotas.resolve(farm, AiMeter.AGENT, at);
        assertThat(quota.state()).isEqualTo(AiUsagePolicyState.LEGACY_UNMETERED);
        assertThat(quota.limit()).isNull();
        assertThat(quota.snapshot()).isEqualTo(snapshot);
        assertThat(quota.purchasedCoverageEnd()).isEqualTo(end);
    }

    @Test void finiteReviewedLegacyCoverageRemainsUnmetered() {
        effective(PolicyState.LEGACY_COMPAT, null, start, end);
        var quota = quotas.resolve(farm, AiMeter.VISION, at);
        assertThat(quota.state()).isEqualTo(AiUsagePolicyState.LEGACY_UNMETERED);
        assertThat(quota.purchasedCoverageEnd()).isEqualTo(end);
    }

    @Test void schemaOneDefaultDoesNotManufactureMonthlyUnlimited() {
        effective(PolicyState.EXPLICIT, snapshot(1), null, null);
        assertThat(quotas.resolve(farm, AiMeter.AGENT, at).state()).isEqualTo(AiUsagePolicyState.UNCONFIGURED);
        assertThat(quotas.resolve(farm, AiMeter.AGENT, at).limit()).isNull();
    }

    @Test void unconfiguredDefaultStaysUnconfigured() {
        effective(PolicyState.UNCONFIGURED, null, null, null);
        assertThat(quotas.resolve(farm, AiMeter.AGENT, at).state()).isEqualTo(AiUsagePolicyState.UNCONFIGURED);
    }

    @Test void unknownLegacyDurationFailsClosedRatherThanUnlimited() {
        effective(PolicyState.LEGACY_COMPAT, null, start, null);
        assertThatThrownBy(() -> quotas.resolve(farm, AiMeter.AGENT, at))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test void unresolvedCoverageFailureIsNotSwallowed() {
        when(entitlements.resolve(farm, at)).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> quotas.resolve(farm, AiMeter.VISION, at))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private PolicySnapshot snapshot(int version) {
        return new PolicySnapshot(plan, 4, new EntitlementPolicy(version, Set.of(Capability.AI_AGENT),
                version == 1 ? new PolicyLimits(100L, null) : new PolicyLimits(100L, null, 31L, 0L)));
    }

    private void effective(PolicyState state, PolicySnapshot snapshot, Instant from, Instant until) {
        when(entitlements.resolve(farm, at)).thenReturn(new EffectivePolicy(farm, plan, state, snapshot, from, until));
    }
}
