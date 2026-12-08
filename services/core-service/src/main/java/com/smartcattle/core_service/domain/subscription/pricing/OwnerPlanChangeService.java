package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.pricing.PlanPurchaseQuoteService.FieldError;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.ScheduledChange;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository;
import com.smartcattle.core_service.domain.subscription.service.OwnerSubscriptionNotices;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OwnerPlanChangeService {
    private final FarmBillingAccess access;
    private final OwnerPurchaseOrderRepository purchases;
    private final OwnerPlanChangeRepository changes;
    private final OwnerPlanTermRepository terms;
    private final OwnerPlanCatalog catalog;
    private final EntitlementUsageRepository usage;
    private final Clock aiUsageClock;
    private final OwnerSubscriptionNotices notices;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ScheduledChange> get(UUID farm) {
        UUID owner = access.require(farm);
        requireCurrentOwner(farm, owner);
        return purchases.renewalBasisIncludingGrace(owner, aiUsageClock.instant())
                .flatMap(basis -> changes.pending(owner, basis.id()));
    }

    @Transactional
    public ScheduledChange schedule(UUID farm, UUID plan, int cows) {
        UUID owner = lockOwner(farm);
        Instant now = Instant.now();
        var basis = purchases.renewalBasisIncludingGrace(owner, now)
                .orElseThrow(() -> changed("A paid owner term within its renewal period is required"));
        var current = terms.accessAt(owner, now).map(OwnerPlanTermRepository.Access::term)
                .orElseThrow(() -> changed("The owner term changed"));
        var target = catalog.published(plan).orElseThrow(() -> new FieldError("planId", "Select an active plan with a pricing formula"));
        PlanQuote quote;
        try {
            quote = target.formula().quote(cows);
        } catch (AppException failure) {
            throw new FieldError("cows", "Select a positive herd size that matches the plan's purchase step");
        } catch (ArithmeticException failure) {
            throw new FieldError("planId", "The selected plan exceeds the supported price or allowance range");
        }
        if (quote.priceVnd() <= 0) {
            throw new FieldError("planId", "A scheduled downgrade requires a positive renewal price");
        }
        if ((current.planId().equals(plan) && current.herdSize() == cows)
                || quote.priceVnd() > current.priceVnd().longValueExact()) {
            throw changed("The requested change must cost no more than the current term and change its plan or herd size");
        }
        var used = usage.countForOwner(owner, now, null);
        if (used.activeCattle() > cows) throw new FieldError("cows", "The new herd size must cover current cattle");
        if (used.workerSeats() > quote.staffSeats() || used.farms() > quote.farms()) {
            throw new FieldError("planId", "The plan must cover current staff and farms");
        }
        if (changes.nextPaidRenewal(owner, basis.endsAt()).isPresent()) {
            throw changed("A paid renewal is already scheduled");
        }
        var prior = changes.pending(owner, basis.id());
        if (prior.isPresent() && prior.get().planId().equals(plan) && prior.get().cows() == cows) return prior.get();
        changes.schedule(owner, basis.id(), plan, cows, now);
        var choice = changes.pending(owner, basis.id()).orElseThrow(() -> changed("The owner term changed"));
        notices.scheduled(farm, owner, basis.id(), choice, now);
        return choice;
    }

    @Transactional
    public void cancel(UUID farm) {
        UUID owner = lockOwner(farm);
        Instant now = Instant.now();
        purchases.renewalBasisIncludingGrace(owner, now).ifPresent(basis -> changes.pending(owner, basis.id()).ifPresent(choice -> {
            changes.cancel(owner, basis.id(), now);
            notices.cancelled(farm, owner, basis.id(), choice);
        }));
    }

    private UUID lockOwner(UUID farm) {
        UUID owner = access.lock(farm);
        purchases.lockPurchases(owner);
        requireCurrentOwner(farm, owner);
        if (purchases.hasUnresolved(owner, Instant.now())) {
            throw new AppException(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN, "Resolve the owner's open order first");
        }
        return owner;
    }

    private void requireCurrentOwner(UUID farm, UUID owner) {
        if (!purchases.isCurrentOwner(farm, owner)) throw new AppException(ErrorCode.FORBIDDEN);
    }

    private AppException changed(String message) {
        return new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, message);
    }
}
