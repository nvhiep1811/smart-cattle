package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.pricing.BillingPeriodCalendar;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing;
import com.smartcattle.core_service.domain.subscription.pricing.OwnerPlanChangePricing;
import com.smartcattle.core_service.domain.subscription.pricing.PlanQuote;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository.RenewalBasis;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OwnerPurchaseService {
    private static final int ANNUAL_MONTHS = 12;
    private static final int SELF_SERVICE_HERD_LIMIT = 1_000;
    // owner_plan_terms.price_vnd is NUMERIC(14,2), with whole VND in the order.
    private static final long MAX_TERM_PRICE_VND = 999_999_999_999L;
    private final FarmBillingAccess access;
    private final SubscriptionOrderRepository orders;
    private final OwnerPurchaseOrderRepository purchases;
    private final PaymentSettlementRepository payments;
    private final EntitlementUsageRepository usage;
    private final OwnerPlanTermRepository terms;
    private final OwnerPlanChangeRepository changes;
    private final OwnerPlanChangePricing upgradePricing;
    private final OwnerSubscriptionNotices notices;

    @Transactional(propagation = Propagation.MANDATORY)
    public SubscriptionOrderDto prepare(UUID farm, UUID owner, String key,
            PrepareSubscriptionOrderRequest request, int preparationMinutes) {
        if (request.operation() != Operation.PURCHASE) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Account checkout currently supports new purchases only");
        }
        return prepareOrder(farm, owner, key, request, preparationMinutes, -1);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SubscriptionOrderDto prepareRenewal(UUID farm, UUID owner, String key,
            PrepareSubscriptionOrderRequest request, int preparationMinutes, int renewalWindowDays) {
        return prepareOrder(farm, owner, key, request, preparationMinutes, renewalWindowDays);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SubscriptionOrderDto prepareUpgrade(UUID farm, UUID owner, String key,
            PrepareSubscriptionOrderRequest request, int preparationMinutes) {
        return prepareOrder(farm, owner, key, request, preparationMinutes, -1);
    }

    private SubscriptionOrderDto prepareOrder(UUID farm, UUID owner, String key,
            PrepareSubscriptionOrderRequest request, int preparationMinutes, int renewalWindowDays) {
        purchases.lockPurchases(owner); // The caller already holds the farm lock.
        boolean renew = request.operation() == Operation.RENEW;
        boolean upgrade = request.operation() == Operation.CHANGE;
        RenewalBasis basis = renew || upgrade ? requirePaidBasis(owner, upgrade) : null;
        boolean fixedPlan = purchases.isFixedPeriodPlan(request.planId())
                || request.billingPeriodMonths() != null
                || (basis != null && basis.schemaVersion() == 4);
        if (fixedPlan) {
            return prepareFixedOrder(farm, owner, key, request, preparationMinutes, renewalWindowDays, basis);
        }
        var scheduled = basis == null ? null : changes.pending(owner, basis.id()).orElse(null);
        if (upgrade && scheduled != null) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Cancel the scheduled downgrade before upgrading");
        }
        int cows = request.herdSize() == null ? 0 : request.herdSize();
        if (renew) {
            UUID renewalPlan = scheduled == null ? basis.planId() : scheduled.planId();
            Integer renewalCows = scheduled == null ? basis.herdSize() : scheduled.cows();
            if (renewalCows == null || !renewalPlan.equals(request.planId())) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Renewal requires its current or scheduled planId");
            }
            if (request.herdSize() != null && cows != renewalCows) {
                throw new AppException(ErrorCode.INVALID_INPUT, "herdSize: Renewal requires its current or scheduled herd size");
            }
            cows = renewalCows;
        }
        if (cows < 1 || cows > SELF_SERVICE_HERD_LIMIT) {
            throw new AppException(ErrorCode.INVALID_INPUT, "herdSize: Must be between 1 and 1000 cattle");
        }

        var selected = orders.lockOffer(request.planId());
        if (!owner.equals(access.require(farm)) || !purchases.isCurrentOwner(farm, owner)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var plan = selected.plan();
        if (selected.version() != request.expectedPlanVersion()) {
            throw new AppException(ErrorCode.SERVICE_PLAN_VERSION_MISMATCH, "Service plan version changed");
        }
        if (!"ACTIVE".equals(selected.status()) || !"VND".equals(plan.currency())) {
            throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The plan is unavailable");
        }
        var pricing = purchases.pricing(plan.id()).filter(value -> value.revision() > 0)
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The plan has no published formula"));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (purchases.hasUnresolved(owner, now)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN, "The owner already has an unresolved subscription order");
        }
        if (renew) {
            validateRenewal(owner, basis, now, renewalWindowDays, ANNUAL_MONTHS);
        } else if (!upgrade && purchases.hasPaidCoverage(owner, now)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner already has paid coverage");
        }
        PlanQuote quote;
        try {
            quote = pricing.formula().quote(cows);
        } catch (ArithmeticException overflow) {
            throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The calculated price or allowance is out of range");
        }
        var usageNow = usage.countForOwner(owner, now, null);
        if (usageNow.activeCattle() > cows) {
            throw new AppException(ErrorCode.INVALID_INPUT, "herdSize: Must cover active cattle across the owner's farms");
        }
        if (usageNow.workerSeats() > quote.staffSeats() || usageNow.farms() > quote.farms()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "planId: Must cover staff and farms already in use");
        }
        if (quote.priceVnd() <= 0 || quote.priceVnd() > MAX_TERM_PRICE_VND) {
            throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The calculated price is not a supported paid amount");
        }

        long payable = upgrade ? upgradePayable(owner, basis, now, plan.id(), quote) : quote.priceVnd();
        var offer = new ServicePlanDto(plan.id(), plan.code(), plan.name(), BigDecimal.valueOf(payable),
                plan.currency(), ANNUAL_MONTHS, false, plan.features(), plan.limits(), selected.version());
        var snapshot = new PolicySnapshot(plan.id(), pricing.revision(), purchasedPolicy(quote));
        Instant expiresAt = now.plus(preparationMinutes, ChronoUnit.MINUTES);
        Instant basisEnd = basis == null ? null : basis.endsAt();
        Instant checkoutEnd = renew && !now.isBefore(basisEnd) ? basisEnd.plus(OwnerPlanTermRepository.GRACE) : basisEnd;
        if (checkoutEnd != null && checkoutEnd.isBefore(expiresAt)) expiresAt = checkoutEnd;
        var order = new SubscriptionOrderDto(UUID.randomUUID(), farm, selected.version(), request.operation(), offer,
                basisEnd, "PREPARED", now, expiresAt, PolicyState.EXPLICIT, snapshot, null, null, null, owner, cows);
        orders.insert(order, owner, key, snapshot);
        if (renew) purchases.bindRenewal(farm, owner, order.id(), basis.id(), scheduled == null ? null : scheduled.id());
        if (upgrade) changes.bindUpgrade(farm, owner, order.id(), basis.id(), quote.priceVnd());
        return order;
    }

    private SubscriptionOrderDto prepareFixedOrder(UUID farm, UUID owner, String key,
            PrepareSubscriptionOrderRequest request, int preparationMinutes, int renewalWindowDays, RenewalBasis basis) {
        boolean renew = request.operation() == Operation.RENEW;
        boolean upgrade = request.operation() == Operation.CHANGE;
        if (request.herdSize() != null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Fixed-period plans do not accept herdSize");
        }
        var scheduled = basis == null ? null : changes.pending(owner, basis.id()).orElse(null);
        if (upgrade && scheduled != null) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Cancel the scheduled downgrade before upgrading");
        }
        Integer requestedPeriod = request.billingPeriodMonths();
        int period;
        if (renew) {
            UUID renewalPlan = scheduled == null ? basis.planId() : scheduled.planId();
            int renewalPeriod = scheduled != null && scheduled.billingPeriodMonths() != null
                    ? scheduled.billingPeriodMonths() : basis.billingPeriodMonths();
            if (!renewalPlan.equals(request.planId())) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Renewal requires its current or scheduled planId");
            }
            if (requestedPeriod != null && requestedPeriod != renewalPeriod) {
                throw new AppException(ErrorCode.INVALID_INPUT, "billingPeriodMonths: Renewal requires its current or scheduled billing period");
            }
            period = renewalPeriod;
        } else {
            if (requestedPeriod == null) {
                throw new AppException(ErrorCode.INVALID_INPUT, "billingPeriodMonths: Must be 1 or 12");
            }
            FixedPlanPricing.validateBillingPeriodMonths(requestedPeriod);
            period = requestedPeriod;
        }

        var selected = orders.lockOffer(request.planId());
        if (!owner.equals(access.require(farm)) || !purchases.isCurrentOwner(farm, owner)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var plan = selected.plan();
        if (selected.version() != request.expectedPlanVersion()) {
            throw new AppException(ErrorCode.SERVICE_PLAN_VERSION_MISMATCH, "Service plan version changed");
        }
        if (!"ACTIVE".equals(selected.status()) || !"VND".equals(plan.currency()) || plan.defaultPlan()) {
            throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "The selected plan is not purchasable");
        }
        var fixedOffer = purchases.fixedPeriodOffer(plan.id(), period)
                .filter(o -> !o.defaultPlan() && o.priceVnd() > 0 && o.priceVnd() <= MAX_TERM_PRICE_VND)
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE,
                        "The selected billing period is not active or purchasable"));
        if (request.expectedPriceRevision() != null && request.expectedPriceRevision() != fixedOffer.priceRevision()) {
            throw new AppException(ErrorCode.SERVICE_PLAN_VERSION_MISMATCH, "The billing period price revision changed");
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (purchases.hasUnresolved(owner, now)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN, "The owner already has an unresolved subscription order");
        }
        if (renew) {
            validateRenewal(owner, basis, now, renewalWindowDays, period);
        } else if (!upgrade && purchases.hasPaidCoverage(owner, now)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner already has paid coverage");
        }

        long payable;
        if (upgrade) {
            if (basis.schemaVersion() != 4 || basis.billingPeriodMonths() != period) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED,
                        "Mid-term upgrade requires matching billing period; schedule a period change for renewal instead");
            }
            if (basis.planId().equals(plan.id()) || fixedOffer.priceVnd() <= basis.fullPeriodPriceVnd()) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED,
                        "An upgrade must target a higher-priced plan on the same billing period");
            }
            payable = upgradePricing.fixedUpgradePayable(
                    basis.startsAt(), basis.endsAt(), basis.fullPeriodPriceVnd(), fixedOffer.priceVnd(), now);
        } else {
            payable = fixedOffer.priceVnd();
        }

        var offer = new ServicePlanDto(plan.id(), plan.code(), plan.name(), BigDecimal.valueOf(payable),
                plan.currency(), period, false, plan.features(), plan.limits(), selected.version());
        var snapshot = new PolicySnapshot(plan.id(), fixedOffer.policyRevision(), fixedOffer.policy().toEntitlementPolicy());
        Instant expiresAt = now.plus(preparationMinutes, ChronoUnit.MINUTES);
        Instant basisEnd = basis == null ? null : basis.endsAt();
        Instant checkoutEnd = renew && !now.isBefore(basisEnd) ? basisEnd.plus(OwnerPlanTermRepository.GRACE) : basisEnd;
        if (checkoutEnd != null && checkoutEnd.isBefore(expiresAt)) expiresAt = checkoutEnd;
        var order = new SubscriptionOrderDto(UUID.randomUUID(), farm, selected.version(), request.operation(), offer,
                basisEnd, "PREPARED", now, expiresAt, PolicyState.EXPLICIT, snapshot, null, null, null,
                owner, null, period, fixedOffer.priceRevision());
        orders.insert(order, owner, key, snapshot);
        if (renew) purchases.bindRenewal(farm, owner, order.id(), basis.id(), scheduled == null ? null : scheduled.id());
        if (upgrade) changes.bindUpgrade(farm, owner, order.id(), basis.id(), fixedOffer.priceVnd(), period);
        return order;
    }

    private RenewalBasis requirePaidBasis(UUID owner, boolean upgrade) {
        Instant now = Instant.now();
        return (upgrade ? purchases.renewalBasis(owner, now) : purchases.renewalBasisIncludingGrace(owner, now))
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED,
                        "An unexpired paid owner term is required for " + (upgrade ? "an upgrade" : "renewal")));
    }

    private long upgradePayable(UUID owner, RenewalBasis basis, Instant now, UUID plan, PlanQuote target) {
        var current = terms.effectiveAt(owner, now).filter(term -> term.id().equals(basis.id()))
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner term for upgrade changed"));
        long difference = target.priceVnd() - current.priceVnd().longValueExact();
        if (!now.isBefore(basis.endsAt()) || difference <= 0
                || (current.planId().equals(plan) && Objects.equals(current.herdSize(), target.cows()))) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An upgrade must change the plan or herd size and increase the annual price");
        }
        return upgradePricing.payable(basis.id(), basis.endsAt(), difference, now);
    }

    private void validateRenewal(UUID owner, RenewalBasis basis, Instant now, int windowDays, int nextPeriodMonths) {
        if (!now.isBefore(basis.endsAt().plus(OwnerPlanTermRepository.GRACE))) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An unexpired paid owner term is required for renewal");
        }
        if (windowDays >= 0) {
            Instant opensAt = basis.endsAt().minus(windowDays, ChronoUnit.DAYS);
            if (now.isBefore(opensAt)) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Renewal opens at " + opensAt);
            }
        }
        if (purchases.hasRenewalOrOverlappingTerm(owner, basis, BillingPeriodCalendar.addPeriodUtc(basis.endsAt(), nextPeriodMonths))) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "A successor to the current owner term is already scheduled");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> apply(PendingSettlement pending) {
        var metadata = payments.lockedOwnerPurchase(pending.farmId(), pending.orderId()).orElse(null);
        if (metadata == null || pending.policySnapshot() == null) {
            return Optional.empty();
        }
        int schemaVersion = pending.policySnapshot().policy().schemaVersion();
        if (schemaVersion == 4) {
            return applyFixed(pending, metadata);
        }
        if (metadata.herdSize() == null || !matchesPaidOffer(pending, metadata.herdSize())) {
            return Optional.empty();
        }
        UUID owner = metadata.owner();
        purchases.lockPurchases(owner);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (!purchases.isCurrentOwner(pending.farmId(), owner)) {
            return Optional.empty();
        }
        Instant startsAt;
        Instant endsAt;
        BigDecimal annualPrice = pending.offer().price();
        if (pending.operation() == Operation.RENEW) {
            var basis = purchases.lockedRenewalBasis(pending.farmId(), owner, pending.orderId()).orElse(null);
            if (basis == null || !now.isBefore(basis.endsAt().plus(OwnerPlanTermRepository.GRACE))
                    || purchases.hasRenewalOrOverlappingTerm(owner, basis, annualEnd(basis.endsAt()))) {
                return Optional.empty();
            }
            if (changes.pending(owner, basis.id()).isPresent()
                    && !coversUsage(owner, now, pending.policySnapshot().policy().limits())) {
                return Optional.empty();
            }
            startsAt = basis.endsAt();
            endsAt = annualEnd(startsAt);
        } else if (pending.operation() == Operation.CHANGE) {
            var basis = changes.lockUpgrade(pending.farmId(), owner, pending.orderId(), now).orElse(null);
            if (basis == null || changes.pending(owner, basis.basisId()).isPresent()) return Optional.empty();
            changes.convertToUpgrade(owner, basis, now);
            startsAt = now;
            endsAt = basis.endsAt();
            annualPrice = BigDecimal.valueOf(basis.annualPriceVnd());
        } else if (pending.operation() == Operation.PURCHASE && !purchases.hasPaidCoverage(owner, now)) {
            terms.effectiveAt(owner, now).ifPresent(free -> terms.convertFree(owner, free.id(), now));
            startsAt = now;
            endsAt = annualEnd(startsAt);
        } else {
            return Optional.empty();
        }
        var term = new OwnerTerm(UUID.randomUUID(), owner, pending.planId(), metadata.herdSize(), annualPrice,
                startsAt, endsAt, pending.policySnapshot(), ANNUAL_MONTHS, annualPrice.longValueExact());
        terms.insertForOrder(term, pending.orderId());
        if (pending.operation() == Operation.CHANGE) notices.upgraded(pending.farmId(), term, pending.offer().name());
        if (pending.operation() == Operation.RENEW) changes.consumeRenewalChoice(pending.farmId(), owner, pending.orderId());
        return Optional.of(now);
    }

    private Optional<Instant> applyFixed(PendingSettlement pending, PaymentSettlementRepository.OwnerPurchase metadata) {
        if (metadata.herdSize() != null || metadata.billingPeriodMonths() == null
                || !matchesFixedPaidOffer(pending, metadata.billingPeriodMonths())) {
            return Optional.empty();
        }
        int period = metadata.billingPeriodMonths();
        UUID owner = metadata.owner();
        purchases.lockPurchases(owner);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (!purchases.isCurrentOwner(pending.farmId(), owner)) {
            return Optional.empty();
        }
        Instant startsAt;
        Instant endsAt;
        long fullPeriodPrice = pending.paidAmount();
        if (pending.operation() == Operation.RENEW) {
            var basis = purchases.lockedRenewalBasis(pending.farmId(), owner, pending.orderId()).orElse(null);
            if (basis == null || !now.isBefore(basis.endsAt().plus(OwnerPlanTermRepository.GRACE))) {
                return Optional.empty();
            }
            Instant nextEnd = BillingPeriodCalendar.addPeriodUtc(basis.endsAt(), period);
            if (purchases.hasRenewalOrOverlappingTerm(owner, basis, nextEnd)) {
                return Optional.empty();
            }
            startsAt = basis.endsAt();
            endsAt = nextEnd;
        } else if (pending.operation() == Operation.CHANGE) {
            var basis = changes.lockUpgrade(pending.farmId(), owner, pending.orderId(), now).orElse(null);
            if (basis == null || basis.billingPeriodMonths() != period
                    || changes.pending(owner, basis.basisId()).isPresent()) {
                return Optional.empty();
            }
            changes.convertToUpgrade(owner, basis, now);
            startsAt = now;
            endsAt = basis.endsAt();
            fullPeriodPrice = basis.fullPeriodPriceVnd();
        } else if (pending.operation() == Operation.PURCHASE && !purchases.hasPaidCoverage(owner, now)) {
            terms.effectiveAt(owner, now).ifPresent(free -> terms.convertFree(owner, free.id(), now));
            startsAt = now;
            endsAt = BillingPeriodCalendar.addPeriodUtc(startsAt, period);
        } else {
            return Optional.empty();
        }
        BigDecimal termPrice = BigDecimal.valueOf(fullPeriodPrice);
        var term = new OwnerTerm(UUID.randomUUID(), owner, pending.planId(), null, termPrice,
                startsAt, endsAt, pending.policySnapshot(), period, fullPeriodPrice);
        terms.insertForOrder(term, pending.orderId());
        if (pending.operation() == Operation.CHANGE) notices.upgraded(pending.farmId(), term, pending.offer().name());
        if (pending.operation() == Operation.RENEW) changes.consumeRenewalChoice(pending.farmId(), owner, pending.orderId());
        return Optional.of(now);
    }

    private Instant annualEnd(Instant startsAt) {
        return startsAt.atOffset(ZoneOffset.UTC).plusMonths(ANNUAL_MONTHS).toInstant();
    }

    private boolean coversUsage(UUID owner, Instant at, PolicyLimits limits) {
        var used = usage.countForOwner(owner, at, null);
        return used.activeCattle() <= limits.activeCattle()
                && used.workerSeats() <= limits.workerSeats()
                && used.farms() <= limits.farms();
    }

    private boolean matchesPaidOffer(PendingSettlement pending, int cows) {
        var snapshot = pending.policySnapshot();
        var offer = pending.offer();
        return "VERIFIED".equals(pending.eventState()) && pending.policyState() == PolicyState.EXPLICIT
                && snapshot != null && snapshot.policy().schemaVersion() == 3 && snapshot.policyRevision() > 0
                && pending.planId().equals(snapshot.planId()) && pending.planId().equals(offer.id())
                && Long.valueOf(cows).equals(snapshot.policy().limits().activeCattle())
                && "VND".equals(pending.currency()) && "VND".equals(offer.currency())
                && Integer.valueOf(ANNUAL_MONTHS).equals(offer.billingPeriodMonths())
                && pending.paidAmount() > 0 && pending.paidAmount() <= MAX_TERM_PRICE_VND
                && pending.expectedAmount() == pending.paidAmount() && offer.price() != null
                && offer.price().compareTo(BigDecimal.valueOf(pending.paidAmount())) == 0;
    }

    private boolean matchesFixedPaidOffer(PendingSettlement pending, int period) {
        var snapshot = pending.policySnapshot();
        var offer = pending.offer();
        return "VERIFIED".equals(pending.eventState()) && pending.policyState() == PolicyState.EXPLICIT
                && snapshot != null && snapshot.policy().schemaVersion() == 4 && snapshot.policyRevision() > 0
                && pending.planId().equals(snapshot.planId()) && pending.planId().equals(offer.id())
                && (period == FixedPlanPricing.MONTHLY_PERIOD || period == FixedPlanPricing.YEARLY_PERIOD)
                && "VND".equals(pending.currency()) && "VND".equals(offer.currency())
                && Integer.valueOf(period).equals(offer.billingPeriodMonths())
                && pending.paidAmount() > 0 && pending.paidAmount() <= MAX_TERM_PRICE_VND
                && pending.expectedAmount() == pending.paidAmount() && offer.price() != null
                && offer.price().compareTo(BigDecimal.valueOf(pending.paidAmount())) == 0;
    }

    private EntitlementPolicy purchasedPolicy(PlanQuote quote) {
        var capabilities = EnumSet.noneOf(Capability.class);
        if (quote.aiVisionMonthly() != null) capabilities.add(Capability.AI_VISION);
        if (quote.aiAgentMonthly() != null) capabilities.add(Capability.AI_AGENT);
        if (quote.fcrReport()) capabilities.add(Capability.FCR_REPORT);
        if (quote.lotProfit()) capabilities.add(Capability.LOT_PROFIT);
        return new EntitlementPolicy(3, capabilities,
                new PolicyLimits((long) quote.cows(), (long) quote.staffSeats(),
                        quote.aiAgentMonthly() == null ? 0L : quote.aiAgentMonthly(),
                        quote.aiVisionMonthly() == null ? 0L : quote.aiVisionMonthly(), (long) quote.farms()));
    }
}
