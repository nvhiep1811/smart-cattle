package com.smartcattle.core_service.domain.subscription.pricing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.NextTerm;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.ScheduledChange;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository.RenewalBasis;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionSharedCapsRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PlanPurchaseQuoteService {
    private static final int SELF_SERVICE_HERD_LIMIT = 1_000;
    private final FarmBillingAccess access;
    private final EntitlementResolver resolver;
    private final EntitlementUsageRepository usage;
    private final OwnerPlanTermRepository terms;
    private final OwnerPurchaseOrderRepository renewals;
    private final OwnerPlanChangeRepository changes;
    private final OwnerPlanChangePricing upgradePricing;
    private final OwnerPlanCatalog catalog;
    private final SubscriptionSharedCapsRepository sharedCaps;
    private final Clock aiUsageClock;
    @Value("${app.subscription.renewal.window-days:7}")
    private int renewalWindowDays;

    public enum Operation { NEW, UPGRADE, DOWNGRADE, RENEW }
    public record Plan(UUID id, String name) {}
    public record PurchaseQuote(Plan plan, PlanQuote quote, Operation operation, long payableVnd,
            Instant appliesAt, Instant endsAt, long daysLeft,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant renewalOpensAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) NextTerm nextTerm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean returnsToFreeOnExpiry,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer billingPeriodMonths,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long priceRevision) {
        public PurchaseQuote(Plan plan, PlanQuote quote, Operation operation, long payableVnd,
                Instant appliesAt, Instant endsAt, long daysLeft, Instant renewalOpensAt,
                NextTerm nextTerm, Boolean returnsToFreeOnExpiry) {
            this(plan, quote, operation, payableVnd, appliesAt, endsAt, daysLeft, renewalOpensAt,
                    nextTerm, returnsToFreeOnExpiry, null, null);
        }
    }

    public static final class FieldError extends RuntimeException {
        private final String field;

        public FieldError(String field, String message) {
            super(message);
            this.field = field;
        }

        public String field() { return field; }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PurchaseQuote quote(UUID farm, UUID planId, int cows) {
        return quote(farm, planId, cows, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PurchaseQuote quote(UUID farm, UUID planId, Integer cows, Integer billingPeriodMonths) {
        UUID owner = access.require(farm);
        if (!owner.equals(resolver.ownerOf(farm))) throw new AppException(ErrorCode.FORBIDDEN);
        Instant at = aiUsageClock.instant();
        var basis = renewals.renewalBasisIncludingGrace(owner, at).orElse(null);
        var scheduled = basis == null ? null : changes.pending(owner, basis.id()).orElse(null);
        // Resolve the booked target before choosing the pricing model. A v3 owner can renew onto v4.
        boolean currentSelection = basis != null && basis.planId().equals(planId)
                && (basis.schemaVersion() == 4
                        ? cows == null && Integer.valueOf(basis.billingPeriodMonths()).equals(billingPeriodMonths)
                        : billingPeriodMonths == null && java.util.Objects.equals(basis.herdSize(), cows));
        if (currentSelection && scheduled != null) {
            planId = scheduled.planId();
            cows = scheduled.cows();
            billingPeriodMonths = scheduled.billingPeriodMonths();
        }
        if (billingPeriodMonths != null || renewals.isFixedPeriodPlan(planId)) {
            return quoteFixed(owner, planId, cows, billingPeriodMonths, at, basis, scheduled);
        }
        if (cows == null || cows < 1) {
            throw new FieldError("cows", "Select a positive herd size");
        }
        if (cows > SELF_SERVICE_HERD_LIMIT) {
            throw new FieldError("cows", "Contact support to purchase a plan for more than 1,000 cattle");
        }
        var current = terms.accessAt(owner, at).map(OwnerPlanTermRepository.Access::term).orElse(null);
        boolean renewal = currentSelection || (scheduled != null && scheduled.planId().equals(planId)
                && java.util.Objects.equals(scheduled.cows(), cows));
        var target = catalog.published(planId)
                .orElseThrow(() -> new FieldError("planId", "Select an active plan with a pricing formula"));
        PlanQuote quote = planQuote(target.formula(), cows);
        Plan plan = new Plan(target.id(), target.name());
        if (basis == null) {
            validateUsage(owner, quote, at);
            return result(plan, quote, Operation.NEW, quote.priceVnd(), null, annualEnd(at), at, null);
        }
        Instant expires = basis.endsAt();
        NextTerm next = changes.nextPaidRenewal(owner, expires).orElse(null);
        if (quote.priceVnd() == 0) {
            return result(plan, quote, Operation.DOWNGRADE, 0, null, expires, at, next);
        }
        validateUsage(owner, quote, at);
        if (renewal) {
            return result(plan, quote, Operation.RENEW, quote.priceVnd(), expires, annualEnd(expires), at, next);
        }
        long difference = quote.priceVnd() - current.priceVnd().longValueExact();
        if (difference > 0) {
            if (!at.isBefore(expires)) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An upgrade requires a paid term with time remaining");
            }
            if (scheduled != null) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Cancel the scheduled downgrade before upgrading");
            }
            long payable = upgradePricing.payable(basis.id(), expires, difference, at);
            return result(plan, quote, Operation.UPGRADE, payable, null, expires, at, next);
        }
        return result(plan, quote, Operation.DOWNGRADE, 0, expires, annualEnd(expires), at, next);
    }

    private PurchaseQuote quoteFixed(UUID owner, UUID planId, Integer cows, Integer billingPeriodMonths,
            Instant at, RenewalBasis basis, ScheduledChange scheduled) {
        if (cows != null) {
            throw new FieldError("cows", "Fixed-period plans do not accept herd size");
        }
        if (billingPeriodMonths == null || (billingPeriodMonths != 1 && billingPeriodMonths != 12)) {
            throw new FieldError("billingPeriodMonths", "Select 1 or 12 months");
        }
        var offer = renewals.fixedPeriodOffer(planId, billingPeriodMonths)
                .orElseThrow(() -> new FieldError("planId", "Select an active fixed-period plan and billing period"));
        Plan plan = new Plan(offer.planId(), offer.name());
        var caps = sharedCaps.getCurrent();
        PlanQuote summary = new PlanQuote(caps.activeCattleCap(), offer.priceVnd(), caps.workerSeatsCap(), caps.farmsCap(),
                offer.policy().scanOn() ? offer.policy().aiVisionWindowLimit() : null,
                offer.policy().botOn() ? offer.policy().aiAgentWindowLimit() : null,
                offer.policy().fcrReport(), offer.policy().lotProfit());
        if (offer.defaultPlan() || offer.priceVnd() == 0L) {
            if (basis == null) {
                throw new FieldError("planId", "The free plan cannot be purchased");
            }
            NextTerm next = changes.nextPaidRenewal(owner, basis.endsAt()).orElse(null);
            return fixedResult(plan, summary, Operation.DOWNGRADE, 0L, null, basis.endsAt(), at, next,
                    Boolean.TRUE, billingPeriodMonths, offer.priceRevision());
        }
        if (basis == null) {
            return fixedResult(plan, summary, Operation.NEW, offer.priceVnd(), null,
                    BillingPeriodCalendar.addPeriodUtc(at, billingPeriodMonths), at, null,
                    null, billingPeriodMonths, offer.priceRevision());
        }
        Instant expires = basis.endsAt();
        NextTerm next = changes.nextPaidRenewal(owner, expires).orElse(null);
        boolean matchesCurrent = basis.planId().equals(planId) && basis.billingPeriodMonths() == billingPeriodMonths;
        boolean matchesScheduled = scheduled != null && scheduled.planId().equals(planId)
                && java.util.Objects.equals(scheduled.billingPeriodMonths(), billingPeriodMonths);
        if (scheduled == null ? matchesCurrent : matchesScheduled) {
            return fixedResult(plan, summary, Operation.RENEW, offer.priceVnd(), expires,
                    BillingPeriodCalendar.addPeriodUtc(expires, billingPeriodMonths), at, next,
                    null, billingPeriodMonths, offer.priceRevision());
        }
        boolean samePeriodUpgrade = basis.schemaVersion() == 4
                && basis.billingPeriodMonths() == billingPeriodMonths
                && offer.priceVnd() > basis.fullPeriodPriceVnd();
        if (samePeriodUpgrade) {
            if (!at.isBefore(expires)) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An upgrade requires a paid term with time remaining");
            }
            if (scheduled != null) {
                throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Cancel the scheduled downgrade before upgrading");
            }
            long payable = upgradePricing.fixedUpgradePayable(
                    basis.startsAt(), expires, basis.fullPeriodPriceVnd(), offer.priceVnd(), at);
            return fixedResult(plan, summary, Operation.UPGRADE, payable, null, expires, at, next,
                    null, billingPeriodMonths, offer.priceRevision());
        }
        return fixedResult(plan, summary, Operation.DOWNGRADE, 0L, expires,
                BillingPeriodCalendar.addPeriodUtc(expires, billingPeriodMonths), at, next,
                null, billingPeriodMonths, offer.priceRevision());
    }

    private PurchaseQuote fixedResult(Plan plan, PlanQuote quote, Operation operation, long payable,
            Instant appliesAt, Instant endsAt, Instant at, NextTerm nextTerm,
            Boolean freeOnExpiry, int periodMonths, long priceRevision) {
        Duration left = Duration.between(at, endsAt);
        long days = left.toDays();
        if (left.compareTo(Duration.ofDays(days)) > 0) days++;
        Instant opensAt = operation == Operation.RENEW && renewalWindowDays >= 0
                ? appliesAt.minus(renewalWindowDays, ChronoUnit.DAYS) : null;
        return new PurchaseQuote(plan, quote, operation, payable, appliesAt, endsAt, days, opensAt,
                nextTerm, freeOnExpiry, periodMonths, priceRevision);
    }

    private void validateUsage(UUID owner, PlanQuote quote, Instant at) {
        var used = usage.countForOwner(owner, at, null);
        if (used.activeCattle() > quote.cows()) {
            throw new FieldError("cows", "Select a herd size that covers current cattle and matches the plan's purchase step");
        }
        if (used.workerSeats() > quote.staffSeats() || used.farms() > quote.farms()) {
            throw new FieldError("planId", "The plan must cover current staff and farms");
        }
    }

    private PlanQuote planQuote(PlanFormula formula, int cows) {
        try {
            return formula.quote(cows);
        } catch (AppException failure) {
            throw new FieldError("cows", "Select a positive herd size that matches the plan's purchase step");
        } catch (ArithmeticException failure) {
            throw new FieldError("planId", "The selected plan exceeds the supported price or allowance range");
        }
    }

    private Instant annualEnd(Instant start) {
        return start.atOffset(ZoneOffset.UTC).plusYears(1).toInstant();
    }

    private PurchaseQuote result(Plan plan, PlanQuote quote, Operation operation, long payable,
            Instant appliesAt, Instant endsAt, Instant at, NextTerm nextTerm) {
        Duration left = Duration.between(at, endsAt);
        long days = left.toDays();
        if (left.compareTo(Duration.ofDays(days)) > 0) days++;
        Instant opensAt = operation == Operation.RENEW && renewalWindowDays >= 0
                ? appliesAt.minus(renewalWindowDays, ChronoUnit.DAYS) : null;
        Boolean freeOnExpiry = operation == Operation.DOWNGRADE && quote.priceVnd() == 0 ? Boolean.TRUE : null;
        return new PurchaseQuote(plan, quote, operation, payable, appliesAt, endsAt, days, opensAt, nextTerm, freeOnExpiry);
    }
}
