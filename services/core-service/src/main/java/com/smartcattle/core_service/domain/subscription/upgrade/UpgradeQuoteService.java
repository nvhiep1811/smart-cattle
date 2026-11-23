package com.smartcattle.core_service.domain.subscription.upgrade;

import static com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration.MAX_SAFE_PUBLIC_VND;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpgradeQuoteService {
    // Both existing payment-provider amounts and JSON integer consumers require exact IEEE-754 integers.
    private final FarmBillingAccess access;
    private final UpgradeBasisRepository basis;
    private final SubscriptionCreditLedgerRepository credits;
    private final SubscriptionOrderRepository orders;
    private final PlanPolicyRepository policies;
    private final EntitlementPolicyCodec codec;
    private final UpgradeQuoteRepository quotes;
    private final SubscriptionUpgradeProperties properties;
    private final Clock clock;
    private final UpgradeProration arithmetic = new UpgradeProration();

    public UpgradeQuoteService(FarmBillingAccess access, UpgradeBasisRepository basis, SubscriptionCreditLedgerRepository credits,
            SubscriptionOrderRepository orders, PlanPolicyRepository policies, EntitlementPolicyCodec codec,
            UpgradeQuoteRepository quotes, SubscriptionUpgradeProperties properties, @Qualifier("subscriptionUpgradeClock") Clock clock) {
        this.access = access; this.basis = basis; this.credits = credits; this.orders = orders;
        this.policies = policies; this.codec = codec; this.quotes = quotes; this.properties = properties; this.clock = clock;
    }

    @Transactional
    public UpgradeQuoteDto prepare(UUID farm, String key, UpgradeQuoteRequest request) {
        UUID actor = access.lock(farm);
        if (!properties.enabled()) throw conflict();
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}") || request == null
                || request.targetPlanId() == null || request.expectedPlanVersion() == null || request.expectedPlanVersion() < 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String requestHash = hash(farm + ":" + actor + ":" + request.targetPlanId() + ":" + request.expectedPlanVersion());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var prior = quotes.findByKey(farm, actor, key);
        if (prior.isPresent()) {
            if (!prior.get().requestFingerprint().equals(requestHash)) throw conflict();
            return present(prior.get().view(), now);
        }
        for (var expired : quotes.expiredLocal(farm, now)) {
            credits.release(farm, expired.id(), expired.fingerprint());
            quotes.expireLocal(farm, expired, now);
        }
        if (quotes.hasOpen(farm)) throw conflict();
        var selected = orders.lockOffer(request.targetPlanId());
        var targetPolicy = policies.requireSnapshot(request.targetPlanId());
        access.lock(farm); // Recheck after the blocking catalog lock, not a cached User/membership.
        now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var offer = selected.plan();
        if (selected.version() != request.expectedPlanVersion() || !"ACTIVE".equals(selected.status())
                || offer.defaultPlan() || !"VND".equals(offer.currency()) || offer.billingPeriodMonths() == null
                || offer.billingPeriodMonths() < 1 || offer.price() == null || offer.price().signum() <= 0) throw conflict();
        var sources = basis.requireCoverage(farm, now);
        var current = sources.getFirst();
        if (current.planId().equals(offer.id()) || new UpgradePolicyComparison(codec).compare(current.policy().policy(), targetPolicy.policy())
                != UpgradePolicyComparison.Relation.UPGRADE) throw conflict();
        try {
            long targetFullPrice = offer.price().longValueExact();
            var mode = sources.size() == 1 && current.billingPeriodMonths() == offer.billingPeriodMonths()
                    ? UpgradeQuoteDto.Mode.KEEP_EXPIRY : UpgradeQuoteDto.Mode.NEW_TERM;
            long targetCost = mode == UpgradeQuoteDto.Mode.KEEP_EXPIRY
                    ? arithmetic.unusedValue(List.of(new UpgradeProration.PaidSegment(current.termId(), current.pricingStart(), current.end(), targetFullPrice)), now)
                    : targetFullPrice;
            long generated = arithmetic.unusedValue(sources.stream().map(source -> new UpgradeProration.PaidSegment(
                    source.termId(), source.start(), source.end(), source.recognizedVnd())).toList(), now);
            var account = credits.balance(farm);
            var allocation = arithmetic.allocate(targetCost, generated, account.availableVnd());
            long existingReserved = allocation.appliedCredit() - Math.min(targetCost, generated);
            UUID id = UUID.randomUUID();
            long balanceAfter = Math.subtractExact(Math.addExact(account.totalVnd(), generated), allocation.appliedCredit());
            if (targetCost > MAX_SAFE_PUBLIC_VND || generated > MAX_SAFE_PUBLIC_VND || existingReserved > MAX_SAFE_PUBLIC_VND
                    || allocation.cashDue() > MAX_SAFE_PUBLIC_VND || balanceAfter > MAX_SAFE_PUBLIC_VND
                    || sources.stream().anyMatch(source -> source.recognizedVnd() > MAX_SAFE_PUBLIC_VND)) throw conflict();
            Instant deadline = now.plus(properties.quoteTtl()).truncatedTo(ChronoUnit.MICROS);
            if (mode == UpgradeQuoteDto.Mode.KEEP_EXPIRY && current.end().isBefore(deadline)) deadline = current.end();
            credits.reserve(farm, id, requestHash, existingReserved, deadline);
            Instant quotedAt = now;
            var details = sources.stream().map(source -> new UpgradeQuoteDto.SourceCredit(source.termId(), source.sourceOrderId(), source.planId(),
                    source.start(), source.end(), source.recognizedVnd(), arithmetic.unusedValue(List.of(
                    new UpgradeProration.PaidSegment(source.termId(), source.start(), source.end(), source.recognizedVnd())), quotedAt), source.pricingStart())).toList();
            var view = new UpgradeQuoteDto(id, farm, offer.id(), offer.version(), targetPolicy.policyRevision(), mode, targetCost,
                    generated, existingReserved, allocation.cashDue(), balanceAfter,
                    now, deadline, mode == UpgradeQuoteDto.Mode.KEEP_EXPIRY ? current.end() : null,
                    offer.billingPeriodMonths(), "PREPARED", details);
            StringBuilder sourceKey = new StringBuilder();
            for (var source : sources) {
                sourceKey.append(source.termId()).append('|').append(source.sourceOrderId()).append('|').append(source.settlementId())
                        .append('|').append(source.recognizedVnd()).append('|').append(source.billingPeriodMonths()).append('|')
                        .append(source.start()).append('|').append(source.end()).append('|').append(source.pricingStart()).append('|').append(source.policy().policyRevision())
                        .append('|').append(codec.encode(source.policy().policy())).append('\n');
            }
            quotes.insert(actor, key, requestHash, hash(sourceKey.toString()), offer, targetPolicy, sources, view);
            return view;
        } catch (ArithmeticException invalidMoney) { throw conflict(); }
    }

    @Transactional(readOnly = true)
    public UpgradeQuoteDto get(UUID farm, UUID id) {
        access.require(farm);
        return quotes.find(farm, id).map(value -> present(value.view(), clock.instant()))
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Upgrade quote is unavailable"));
    }

    private UpgradeQuoteDto present(UpgradeQuoteDto value, Instant now) {
        return "PREPARED".equals(value.status()) && !value.paymentDeadline().isAfter(now) ? value.withStatus("EXPIRED") : value;
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static AppException conflict() {
        return new AppException(ErrorCode.CONFLICT, "Upgrade quote is unavailable or requires reconciliation");
    }
}
