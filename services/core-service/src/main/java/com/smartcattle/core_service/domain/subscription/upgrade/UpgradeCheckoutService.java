package com.smartcattle.core_service.domain.subscription.upgrade;

import static com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration.MAX_SAFE_PUBLIC_VND;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Quote-bound order preparation and trusted checkout closure; provider IO stays in the existing dispatch path. */
@Service
public class UpgradeCheckoutService {
    private final FarmBillingAccess access;
    private final UpgradeQuoteRepository quotes;
    private final UpgradeCheckoutRepository checkouts;
    private final UpgradeBasisRepository basis;
    private final SubscriptionCreditLedgerRepository credits;
    private final SubscriptionOrderRepository orders;
    private final SubscriptionEntitlementRepository subscriptions;
    private final SubscriptionUpgradeProperties properties;
    private final UpgradeCheckoutClosureRepository closures;
    private final Clock clock;

    public UpgradeCheckoutService(FarmBillingAccess access, UpgradeQuoteRepository quotes, UpgradeCheckoutRepository checkouts,
            UpgradeBasisRepository basis, SubscriptionCreditLedgerRepository credits, SubscriptionOrderRepository orders,
            SubscriptionEntitlementRepository subscriptions, SubscriptionUpgradeProperties properties, UpgradeCheckoutClosureRepository closures,
            @Qualifier("subscriptionUpgradeClock") Clock clock) {
        this.access=access;this.quotes=quotes;this.checkouts=checkouts;this.basis=basis;this.credits=credits;
        this.orders=orders;this.subscriptions=subscriptions;this.properties=properties;this.closures=closures;this.clock=clock;
    }

    @Transactional
    public SubscriptionOrderDto prepare(UUID farm, UUID quoteId) {
        UUID actor = access.lock(farm);
        var frozen = quotes.lock(farm,quoteId).orElseThrow(UpgradeCheckoutService::conflict);
        if (!actor.equals(frozen.actorId())) throw conflict();
        var existing = checkouts.orderId(farm,quoteId);
        if (existing.isPresent()) {
            var order = orders.find(farm,existing.get(),now()).orElseThrow(UpgradeCheckoutService::conflict);
            requireBinding(frozen,order);
            return order;
        }
        if (!"PREPARED".equals(frozen.view().status())) throw conflict();
        requireFresh(frozen);
        orders.expireLocalOrders(farm,now());
        if (orders.hasUnresolved(farm)) throw conflict();
        var active = subscriptions.lockActive(farm);
        if (active.size()!=1 || active.getFirst().defaultPlan()
                || !active.getFirst().planId().equals(frozen.sources().getFirst().planId())) throw conflict();
        UUID id = UUID.randomUUID();
        var quote = frozen.view();
        var previous = active.getFirst();
        var order = new SubscriptionOrderDto(id,farm,quote.planVersion(),Operation.UPGRADE,frozen.offer(),previous.id(),
                previous.expiresAt(),"PREPARED",now(),quote.paymentDeadline(),PolicyState.EXPLICIT,frozen.policy(),quote.cashDueVnd(),quoteId,null);
        orders.insert(order,actor,"cash-upgrade:"+quoteId,frozen.policy());
        checkouts.bind(farm,quoteId,id,quote.cashDueVnd());
        access.lock(farm);
        requireDeadline(quote);
        return orders.find(farm,id,now()).orElseThrow(UpgradeCheckoutService::conflict);
    }

    /** Called before a new provider intent, inside the existing farm-locked dispatch transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long requireDispatchAmount(SubscriptionOrderDto order) {
        UUID actor = access.lock(order.farmId());
        if (order.upgradeQuoteId()==null) throw conflict();
        var frozen = quotes.lock(order.farmId(),order.upgradeQuoteId()).orElseThrow(UpgradeCheckoutService::conflict);
        if (!actor.equals(frozen.actorId()) || !"CHECKOUT".equals(frozen.view().status())
                || !checkouts.orderId(order.farmId(),order.upgradeQuoteId()).filter(order.id()::equals).isPresent()) throw conflict();
        requireBinding(frozen,order);
        requireFresh(frozen);
        access.lock(order.farmId());
        requireDeadline(frozen.view());
        return order.payableVnd();
    }

    /** Trusted observation completion only; no provider IO, fresh user session or entitlement grant. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseResolved(UUID farm, UUID order) {
        var candidate=closures.lock(farm,order);
        if (candidate.isEmpty()) return;
        var closure=candidate.get();
        if (!closures.record(closure)) return;
        credits.release(farm,closure.quoteId(),closure.fingerprint());
        closures.close(closure);
    }

    private void requireFresh(UpgradeQuoteRepository.FrozenQuote frozen) {
        var quote = frozen.view();
        if (!properties.enabled() || quote.cashDueVnd()<=0 || quote.cashDueVnd()>MAX_SAFE_PUBLIC_VND
                || !basis.requireCoverage(quote.farmId(),quote.quotedAt()).equals(frozen.sources())) throw conflict();
        requireDeadline(quote);
        var held = credits.reserve(quote.farmId(),quote.id(),frozen.fingerprint(),quote.existingCreditReservedVnd(),quote.paymentDeadline());
        if (!"HELD".equals(held.status())) throw conflict();
    }

    private void requireBinding(UpgradeQuoteRepository.FrozenQuote frozen, SubscriptionOrderDto order) {
        var quote = frozen.view();
        if (order.operation()!=Operation.UPGRADE || !Objects.equals(order.upgradeQuoteId(),quote.id())
                || !order.farmId().equals(quote.farmId()) || !Objects.equals(order.payableVnd(),quote.cashDueVnd())
                || !order.offer().equals(frozen.offer()) || !Objects.equals(order.policySnapshot(),frozen.policy())
                || order.planVersion()!=quote.planVersion() || !order.expiresAt().equals(quote.paymentDeadline())) throw conflict();
    }

    private void requireDeadline(UpgradeQuoteDto quote) {
        Instant at = now();
        if (at.isBefore(quote.quotedAt()) || !at.isBefore(quote.paymentDeadline())) throw conflict();
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private static AppException conflict() { return new AppException(ErrorCode.CONFLICT,"Upgrade checkout is unavailable or requires reconciliation"); }
}
