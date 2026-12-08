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
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository;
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
    private final Clock aiUsageClock;
    @Value("${app.subscription.renewal.window-days:7}")
    private int renewalWindowDays;

    public enum Operation { NEW, UPGRADE, DOWNGRADE, RENEW }
    public record Plan(UUID id, String name) {}
    public record PurchaseQuote(Plan plan, PlanQuote quote, Operation operation, long payableVnd,
            Instant appliesAt, Instant endsAt, long daysLeft,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant renewalOpensAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) NextTerm nextTerm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean returnsToFreeOnExpiry) {}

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
        UUID owner = access.require(farm);
        if (!owner.equals(resolver.ownerOf(farm))) throw new AppException(ErrorCode.FORBIDDEN);
        if (cows > SELF_SERVICE_HERD_LIMIT) {
            throw new FieldError("cows", "Contact support to purchase a plan for more than 1,000 cattle");
        }
        Instant at = aiUsageClock.instant();
        var current = terms.accessAt(owner, at).map(OwnerPlanTermRepository.Access::term).orElse(null);
        var basis = renewals.renewalBasisIncludingGrace(owner, at).orElse(null);
        var scheduled = basis == null ? null : changes.pending(owner, basis.id()).orElse(null);
        boolean currentSelection = basis != null && basis.planId().equals(planId) && basis.herdSize() == cows;
        boolean renewal = currentSelection || (scheduled != null && scheduled.planId().equals(planId) && scheduled.cows() == cows);
        UUID targetPlan = renewal && scheduled != null ? scheduled.planId() : planId;
        int targetCows = renewal && scheduled != null ? scheduled.cows() : cows;
        var target = catalog.published(targetPlan)
                .orElseThrow(() -> new FieldError("planId", "Select an active plan with a pricing formula"));
        PlanQuote quote = planQuote(target.formula(), targetCows);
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
