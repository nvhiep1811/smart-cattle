package com.smartcattle.core_service.domain.subscription.upgrade;

import static com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration.MAX_SAFE_PUBLIC_VND;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpgradeExecutionService {
    private final FarmBillingAccess access;
    private final UpgradeQuoteRepository quotes;
    private final UpgradeBasisRepository basis;
    private final SubscriptionCreditLedgerRepository credits;
    private final UpgradeApplicationRepository applications;
    private final SubscriptionOrderRepository orders;
    private final SubscriptionEntitlementRepository subscriptions;
    private final SubscriptionLifecycleEmailPublisher lifecycle;
    private final SubscriptionUpgradeProperties properties;
    private final Clock clock;
    private final UpgradeApplicationPolicy timing = new UpgradeApplicationPolicy();

    public UpgradeExecutionService(FarmBillingAccess access, UpgradeQuoteRepository quotes, UpgradeBasisRepository basis,
            SubscriptionCreditLedgerRepository credits, UpgradeApplicationRepository applications, SubscriptionOrderRepository orders,
            SubscriptionEntitlementRepository subscriptions, SubscriptionLifecycleEmailPublisher lifecycle,
            SubscriptionUpgradeProperties properties, @Qualifier("subscriptionUpgradeClock") Clock clock) {
        this.access=access;this.quotes=quotes;this.basis=basis;this.credits=credits;this.applications=applications;
        this.orders=orders;this.subscriptions=subscriptions;this.lifecycle=lifecycle;this.properties=properties;this.clock=clock;
    }

    /** Immutable quote ID is its acceptance version; no request-supplied amount, provider event or approval by AI. */
    @Transactional
    public UpgradeApplicationDto acceptCredits(UUID farm, UUID id) {
        UUID actor = access.lock(farm);
        var frozen = quotes.lock(farm,id).orElseThrow(UpgradeExecutionService::conflict);
        if (!actor.equals(frozen.actorId())) throw conflict();
        var quote = frozen.view();
        if (quote.cashDueVnd()!=0) throw conflict();
        if ("APPLIED".equals(quote.status())) return applications.find(farm,id).orElseThrow(UpgradeExecutionService::conflict);
        if (!properties.enabled()) throw conflict();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        orders.expireLocalOrders(farm,now);
        if (orders.hasUnresolved(farm) || !basis.requireCoverage(farm,quote.quotedAt()).equals(frozen.sources())) throw conflict();
        access.lock(farm);
        now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        final UpgradeApplicationPolicy.Application application;
        try { application=timing.evaluate(quote,frozen.offer().price().longValueExact(),new UpgradeApplicationPolicy.UserAcceptance(now),now); }
        catch (ArithmeticException invalidMoney) { throw conflict(); }
        long converted = 0;
        for (var source : quote.sources()) {
            credits.credit(farm,"convert:"+id+":"+source.termId(),frozen.fingerprint(),source.termId(),source.unusedVnd());
            converted=Math.addExact(converted,source.unusedVnd());
        }
        if (converted!=quote.generatedCreditVnd()) throw conflict();
        credits.consumeConverted(farm,id,frozen.fingerprint(),Math.min(quote.targetCostVnd(),quote.generatedCreditVnd()),quote.existingCreditReservedVnd());
        if (application.delayCreditVnd()>0) credits.compensateDelay(farm,id,frozen.fingerprint(),application.delayCreditVnd());
        long balance = credits.balance(farm).totalVnd();
        if (balance>MAX_SAFE_PUBLIC_VND) throw conflict();
        var result = applications.applyCredit(frozen,actor,application,balance);
        for (UUID cancellation : subscriptions.supersedeCancellations(Timestamp.from(now),farm)) {
            lifecycle.cancellationResolved(farm,cancellation,"SUPERSEDED",subscriptions.cancellationEffectiveAt(cancellation).toInstant());
        }
        quotes.applied(farm,id,result.orderId());
        access.lock(farm); // Abort atomically if account authority changed while a writer waited on a foreign key/row lock.
        Instant finished = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (finished.isBefore(application.startsAt()) || !finished.isBefore(quote.paymentDeadline())
                || !finished.isBefore(result.expiresAt())) throw conflict();
        return result;
    }

    @Transactional(readOnly = true)
    public UpgradeApplicationDto application(UUID farm,UUID id) {
        access.require(farm);
        return applications.find(farm,id).orElseThrow(() ->
                new AppException(ErrorCode.CONFLICT,"Upgrade application is not available"));
    }

    private static AppException conflict() { return new AppException(ErrorCode.CONFLICT,"Upgrade acceptance is unavailable or requires reconciliation"); }
}
