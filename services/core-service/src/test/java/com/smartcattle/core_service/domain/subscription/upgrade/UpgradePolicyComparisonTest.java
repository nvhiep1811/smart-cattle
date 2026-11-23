package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UpgradePolicyComparisonTest {
    private final UpgradePolicyComparison comparison = new UpgradePolicyComparison(new EntitlementPolicyCodec());

    @Test void largerCattleCapacityIsAnUpgradeWithoutRelyingOnPriceOrPlanName() {
        assertThat(comparison.compare(policy(100L, 5L, 20L, 20L), policy(500L, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.UPGRADE);
    }

    @Test void tradingCattleCapacityForFewerWorkersIsNotAnUpgrade() {
        assertThat(comparison.compare(policy(100L, 5L, 20L, 20L), policy(500L, 3L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.INCOMPARABLE);
    }

    @Test void anAiQuotaReductionCannotHideBehindMoreCattleCapacity() {
        assertThat(comparison.compare(policy(100L, 5L, 100L, 100L), policy(500L, 5L, 50L, 100L)))
                .isEqualTo(UpgradePolicyComparison.Relation.INCOMPARABLE);
    }

    @Test void lowerAiQuotaAloneIsADowngrade() {
        assertThat(comparison.compare(policy(100L, 5L, 100L, 100L), policy(100L, 5L, 99L, 100L)))
                .isEqualTo(UpgradePolicyComparison.Relation.DOWNGRADE);
    }

    @Test void nullCattleLimitMeansUnlimitedNotMissingOrZero() {
        assertThat(comparison.compare(policy(100L, 5L, 20L, 20L), policy(null, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.UPGRADE);
        assertThat(comparison.compare(policy(null, 5L, 20L, 20L), policy(Long.MAX_VALUE, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.DOWNGRADE);
    }

    @Test void droppingACapabilityCannotBeCalledAnUpgrade() {
        var current = policy(100L, 5L, 20L, 20L);
        var target = new EntitlementPolicy(2, Set.of(Capability.AI_AGENT), new PolicyLimits(100L, 5L, 20L, 0L));
        assertThat(comparison.compare(current, target)).isEqualTo(UpgradePolicyComparison.Relation.DOWNGRADE);
    }

    @Test void enablingAnAdditionalCapabilityIsNondecreasing() {
        var current = new EntitlementPolicy(2, Set.of(Capability.AI_AGENT), new PolicyLimits(100L, 5L, 20L, 0L));
        assertThat(comparison.compare(current, policy(100L, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.UPGRADE);
    }

    @Test void legacyUnmeteredAiIsNotMistakenForZeroQuota() {
        var current = new EntitlementPolicy(1, Set.of(Capability.AI_AGENT, Capability.AI_VISION), new PolicyLimits(100L, 5L));
        assertThat(comparison.compare(current, policy(100L, 5L, Long.MAX_VALUE, Long.MAX_VALUE)))
                .isEqualTo(UpgradePolicyComparison.Relation.DOWNGRADE);
        assertThat(comparison.compare(current, policy(500L, 5L, 100L, 100L)))
                .isEqualTo(UpgradePolicyComparison.Relation.INCOMPARABLE);
    }

    @Test void legacyPolicyWithoutAiCanUpgradeToFiniteAiWithoutLosingUnmeteredRights() {
        var current = new EntitlementPolicy(1, Set.of(), new PolicyLimits(100L, 5L));
        assertThat(comparison.compare(current, policy(100L, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.UPGRADE);
    }

    @Test void identicalRightsAreNotAnUpgradeEvenIfTheCatalogCallsItPremium() {
        assertThat(comparison.compare(policy(100L, 5L, 20L, 20L), policy(100L, 5L, 20L, 20L)))
                .isEqualTo(UpgradePolicyComparison.Relation.EQUIVALENT);
    }

    @Test void invalidOrUnknownPoliciesDoNotReceiveUpgradeEligibility() {
        var valid = policy(100L, 5L, 20L, 20L);
        assertThatThrownBy(() -> comparison.compare(null, valid)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> comparison.compare(valid,
                new EntitlementPolicy(3, Set.of(), new PolicyLimits(100L, 5L))))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> comparison.compare(valid, policy(100L, -1L, 20L, 20L)))
                .isInstanceOf(AppException.class);
    }

    private static EntitlementPolicy policy(Long cattle, Long workers, Long agent, Long vision) {
        return new EntitlementPolicy(2, Set.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(cattle, workers, agent, vision));
    }
}
