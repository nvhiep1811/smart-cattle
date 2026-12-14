package com.smartcattle.core_service.domain.subscription.entitlement;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerAccountOverviewRepository.FarmMeters;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.Phase;
import com.smartcattle.core_service.domain.subscription.pricing.OwnerPlanCatalog;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.NextTerm;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.ScheduledChange;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionSharedCapsRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageReadService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OwnerAccountOverviewService {
    private final FarmBillingAccess access;
    private final EntitlementResolver resolver;
    private final EntitlementUsageRepository usage;
    private final OwnerPlanTermRepository terms;
    private final OwnerPlanCatalog catalog;
    private final AiUsageReadService aiUsage;
    private final OwnerAccountOverviewRepository overview;
    private final OwnerPlanChangeRepository changes;
    private final SubscriptionSharedCapsRepository sharedCaps;
    private final Clock aiUsageClock;

    public enum State { OK, NEAR_EXPIRY, GRACE, OVER_LIMIT }
    public record Capabilities(boolean fcrReport, boolean lotProfit, boolean supportPriority) {
        public Capabilities(boolean fcrReport, boolean lotProfit) {
            this(fcrReport, lotProfit, false);
        }
    }
    public record Profile(String displayName, String email, String phone, String role) {}
    public record AccountPlan(UUID id, String name, Integer cows, long priceVnd, Instant startedAt,
            Instant endsAt, Long daysLeft, State state,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer billingPeriodMonths) {
        public AccountPlan(UUID id, String name, Integer cows, long priceVnd, Instant startedAt,
                Instant endsAt, Long daysLeft, State state) {
            this(id, name, cows, priceVnd, startedAt, endsAt, daysLeft, state, null);
        }
    }
    public record Meter(String key, long used, Long limit,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resets,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant resetsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long addonRemaining) {
        public Meter(String key, long used, Long limit, String resets) {
            this(key, used, limit, resets, null, null);
        }
    }
    public record FarmUsage(UUID id, String name, long cows, long staff, long scan, long bot) {}
    public record Overview(Profile profile, boolean isFree, AccountPlan plan, List<Meter> meters, List<FarmUsage> farms,
            @JsonInclude(JsonInclude.Include.NON_NULL) ScheduledChange scheduledChange,
            @JsonInclude(JsonInclude.Include.NON_NULL) NextTerm nextTerm) {}

    private record Coverage(AccountPlan plan, PolicyLimits limits) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Capabilities capabilities(UUID farm) {
        UUID owner = requireOwner(farm);
        Instant at = aiUsageClock.instant();
        var term = terms.accessAt(owner, at).orElseThrow(() ->
                new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE)).term();
        var policy = term.snapshot().policy();
        if (policy.schemaVersion() < 4 && term.priceVnd().signum() == 0
                && usage.countForOwner(owner, at, null).exceeds(policy.limits())) {
            return new Capabilities(false, false, false);
        }
        return new Capabilities(policy.capabilities().contains(Capability.FCR_REPORT),
                policy.capabilities().contains(Capability.LOT_PROFIT),
                policy.capabilities().contains(Capability.SUPPORT_PRIORITY));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview get(UUID farm) {
        UUID owner = requireOwner(farm);
        Instant at = aiUsageClock.instant();
        var ownerProfile = overview.profile(owner);
        var profile = new Profile(ownerProfile.displayName(), ownerProfile.email(), null, "FARM_OWNER");
        var effective = terms.accessAt(owner, at);
        var term = effective.map(OwnerPlanTermRepository.Access::term).orElse(null);
        var coverage = term == null ? freeCoverage(ownerProfile.createdAt()) : coverage(term, at);
        var capacity = usage.countForOwner(owner, at, null);
        var rows = overview.ownedFarms(owner, AiPeriod.at(at));
        var farms = rows.stream().map(row -> farmUsage(row, at)).toList();
        long scan = farms.stream().mapToLong(FarmUsage::scan).sum();
        long bot = farms.stream().mapToLong(FarmUsage::bot).sum();
        Instant scanResetsAt = null;
        Instant botResetsAt = null;
        Long scanAddon = null;
        Long botAddon = null;
        if (effective.isPresent() && rows.stream().anyMatch(row -> row.id().equals(farm) && row.active())) {
            for (var meter : aiUsage.get(farm, at).meters()) {
                if (meter.meter() == AiMeter.VISION) {
                    scan = meter.used();
                    scanResetsAt = meter.windowResetsAt();
                    scanAddon = meter.addonBalance();
                }
                if (meter.meter() == AiMeter.AGENT) {
                    bot = meter.used();
                    botResetsAt = meter.windowResetsAt();
                    botAddon = meter.addonBalance();
                }
            }
        }
        PolicyLimits limits = coverage.limits();
        boolean isFixedV4 = term != null && term.snapshot().policy().schemaVersion() == 4;
        List<Meter> meters;
        if (isFixedV4) {
            var caps = sharedCaps.getCurrent();
            String windowReset = "WINDOW_" + limits.aiWindowHours() + "H";
            meters = List.of(
                    new Meter("cows", capacity.activeCattle(), (long) caps.activeCattleCap(), null),
                    new Meter("staff", capacity.workerSeats(), (long) caps.workerSeatsCap(), null),
                    new Meter("scan", scan, limits.aiVisionWindowLimit(), windowReset, scanResetsAt, scanAddon),
                    new Meter("bot", bot, limits.aiAgentWindowLimit(), windowReset, botResetsAt, botAddon),
                    new Meter("farms", capacity.farms(), (long) caps.farmsCap(), null));
        } else {
            meters = List.of(new Meter("cows", capacity.activeCattle(), limits.activeCattle(), null),
                    new Meter("staff", capacity.workerSeats(), limits.workerSeats(), null),
                    new Meter("scan", scan, limits.aiVisionMonthly(), "MONTHLY"),
                    new Meter("bot", bot, limits.aiAgentMonthly(), "MONTHLY"),
                    new Meter("farms", capacity.farms(), limits.farms(), null));
        }
        var plan = coverage.plan();
        boolean free = plan.endsAt() == null && plan.priceVnd() == 0;
        if (!isFixedV4 && free && effective.isPresent() && capacity.exceeds(limits)) {
            plan = new AccountPlan(plan.id(), plan.name(), plan.cows(), plan.priceVnd(), plan.startedAt(),
                    null, null, State.OVER_LIMIT);
        }
        var scheduled = effective.filter(active -> active.phase() != Phase.RETURNED_FREE)
                .flatMap(active -> changes.pending(owner, active.term().id())).orElse(null);
        var next = plan.endsAt() != null
                ? changes.nextPaidRenewal(owner, plan.endsAt()).orElse(null) : null;
        return new Overview(profile, free, plan, meters, farms, scheduled, next);
    }

    private UUID requireOwner(UUID farm) {
        UUID owner = access.require(farm);
        if (!owner.equals(resolver.ownerOf(farm))) throw new AppException(ErrorCode.FORBIDDEN);
        return owner;
    }

    private Coverage freeCoverage(Instant startedAt) {
        var basic = catalog.defaultPlan().orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE));
        var quote = basic.formula().quote(Math.max(1, basic.formula().freeCows()));
        if (quote.priceVnd() != 0) throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        var plan = new AccountPlan(basic.id(), basic.name(), quote.cows(), 0, startedAt, null, null, State.OK);
        return new Coverage(plan, new PolicyLimits((long) quote.cows(), (long) quote.staffSeats(),
                quote.aiAgentMonthly(), quote.aiVisionMonthly(), (long) quote.farms()));
    }

    private Coverage coverage(OwnerTerm term, Instant at) {
        Instant end = term.expiresAt();
        Long days = end == null ? null : daysLeft(at, end);
        boolean isFixedV4 = term.snapshot().policy().schemaVersion() == 4;
        Integer periodMonths = isFixedV4 && end != null ? term.billingPeriodMonths() : null;
        int nearExpiryDays = isFixedV4 && term.billingPeriodMonths() == 1 ? 7 : 30;
        var plan = new AccountPlan(term.planId(), catalog.name(term.planId()), term.herdSize(),
                term.priceVnd().longValueExact(), term.effectiveAt(), end, days, state(at, end, nearExpiryDays), periodMonths);
        return new Coverage(plan, term.snapshot().policy().limits());
    }

    private long daysLeft(Instant at, Instant end) {
        Duration remaining = Duration.between(at, end);
        if (remaining.isNegative()) return -daysLeft(end, at);
        long days = remaining.toDays();
        return remaining.compareTo(Duration.ofDays(days)) > 0 ? days + 1 : days;
    }

    private State state(Instant at, Instant end, int nearExpiryDays) {
        if (end == null) return State.OK;
        if (!at.isBefore(end)) return State.GRACE;
        return !at.isBefore(end.minus(nearExpiryDays, ChronoUnit.DAYS)) ? State.NEAR_EXPIRY : State.OK;
    }

    private FarmUsage farmUsage(FarmMeters row, Instant at) {
        var count = usage.count(row.id(), at);
        return new FarmUsage(row.id(), row.name(), count.activeCattle(), count.workerSeats(), row.scan(), row.bot());
    }
}
