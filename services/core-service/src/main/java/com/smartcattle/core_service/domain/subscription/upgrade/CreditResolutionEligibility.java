package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Restricts new cash-to-credit decisions to the existing paid-upgrade policy, not price/name ranks. */
@Component
class CreditResolutionEligibility {
    private final UpgradeBasisRepository basis;
    private final EntitlementPolicyCodec codec;
    private final CreditResolutionRepository repository;
    private final Clock clock;

    CreditResolutionEligibility(UpgradeBasisRepository basis,EntitlementPolicyCodec codec,CreditResolutionRepository repository,
            @Qualifier("subscriptionUpgradeClock") Clock clock) {
        this.basis=basis;this.codec=codec;this.repository=repository;this.clock=clock;
    }

    Instant requireUsable(UUID farm) {
        var coverage=basis.availableCoverage(farm,clock.instant()).orElseThrow(CreditResolutionEligibility::unavailable);
        if(!repository.activeFarm(farm)) throw unavailable();
        var current=coverage.getFirst();
        // Stable catalog locks keep the selected availability true through the monetary decision.
        var comparison=new UpgradePolicyComparison(codec);
        UUID cursor=null;
        while(true) {
            var offers=repository.offersAfter(cursor);
            requireNotExpired(current.end());
            if(offers.isEmpty()) throw unavailable();
            if(offers.stream().anyMatch(offer->!offer.id().equals(current.planId())
                    && comparison.compare(current.policy().policy(),offer.policy())==UpgradePolicyComparison.Relation.UPGRADE)) return current.end();
            cursor=offers.getLast().id();
        }
    }

    void requireNotExpired(Instant expiresAt) { if(!expiresAt.isAfter(clock.instant())) throw unavailable(); }
    private static AppException unavailable() {
        return new AppException(ErrorCode.CONFLICT,"Farm credit has no currently usable paid upgrade; choose manual refund");
    }
}
