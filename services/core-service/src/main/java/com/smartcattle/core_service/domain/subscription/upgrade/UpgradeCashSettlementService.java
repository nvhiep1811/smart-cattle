package com.smartcattle.core_service.domain.subscription.upgrade;

import static com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration.MAX_SAFE_PUBLIC_VND;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeCashSettlementRepository.ReconciliationReason;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Trusted financial background path; neither an HTTP payment claim nor an AI approval tool. */
@Service
@Transactional(propagation=Propagation.MANDATORY)
public class UpgradeCashSettlementService {
    private final UpgradeCashSettlementRepository payments;
    private final UpgradeQuoteRepository quotes;
    private final UpgradeBasisRepository basis;
    private final SubscriptionCreditLedgerRepository credits;
    private final UpgradeApplicationRepository applications;
    private final SubscriptionEntitlementRepository subscriptions;
    private final SubscriptionLifecycleEmailPublisher lifecycle;
    private final UpgradePaymentTime times;
    private final SubscriptionUpgradeProperties properties;
    private final Clock clock;
    private final UpgradeTimeEvidenceRepository timeEvidence;
    private final UpgradeApplicationPolicy timing=new UpgradeApplicationPolicy();

    public UpgradeCashSettlementService(UpgradeCashSettlementRepository payments,UpgradeQuoteRepository quotes,
            UpgradeBasisRepository basis,SubscriptionCreditLedgerRepository credits,UpgradeApplicationRepository applications,
            SubscriptionEntitlementRepository subscriptions,SubscriptionLifecycleEmailPublisher lifecycle,UpgradePaymentTime times,
            SubscriptionUpgradeProperties properties,@Qualifier("subscriptionUpgradeClock") Clock clock,UpgradeTimeEvidenceRepository timeEvidence) {
        this.payments=payments;this.quotes=quotes;this.basis=basis;this.credits=credits;this.applications=applications;
        this.subscriptions=subscriptions;this.lifecycle=lifecycle;this.times=times;this.properties=properties;this.clock=clock;
        this.timeEvidence=timeEvidence;
    }

    /** Only called after matching the duplicate's full identity, from the trusted verified-provider boundary. */
    public void observeTime(PaymentSettlementDto original,VerifiedPaymentEvent incoming) {
        String raw=incoming.transactionDateTime();String hash=incoming.eventHash();
        if (!"VERIFIED".equals(original.state()) || original.settlementId()==null || original.orderId()==null
                || raw==null || raw.isBlank() || raw.length()>64 || hash==null || hash.isBlank() || hash.length()>64) return;
        var candidate=timeEvidence.lock(original,incoming);
        if (candidate.isEmpty()) return;
        var recorded=timeEvidence.observe(candidate.get(),incoming);
        if (recorded.isEmpty()) return;
        var parsed=times.parse(candidate.get().channel(),raw);
        if (parsed.isEmpty()) return;
        var frozen=quotes.lock(candidate.get().farmId(),candidate.get().quoteId());
        if (frozen.isEmpty()) return;
        var quote=frozen.get().view();Instant paidAt=parsed.get().at();
        if (paidAt.isBefore(quote.quotedAt()) || !paidAt.isBefore(quote.paymentDeadline())
                || paidAt.isBefore(candidate.get().dispatchedAt()) || paidAt.isAfter(recorded.get())
                || (quote.fixedTermEnd()!=null && !clock.instant().isBefore(quote.fixedTermEnd()))) return;
        // Promoting proof is not applying rights. Valid signed facts remain usable across a flag-off window.
        if (timeEvidence.append(candidate.get(),incoming,recorded.get()).isEmpty()) return;
        timeEvidence.resumeTimeUnproven(candidate.get()); // Replay cannot reset a lease; Owner choice still fences reopening.
    }

    public boolean applicationEnabled() { return properties.enabled(); }

    public Optional<UpgradeApplicationDto> apply(PendingSettlement pending) {
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Upgrade application is paused");
        var evidence=payments.evidence(pending);
        if (evidence.isEmpty()) return reconcile(pending);
        var proof=evidence.get();var frozen=quotes.lock(pending.farmId(),proof.quoteId());
        if (frozen.isEmpty()) return reconcile(pending);
        var snapshot=frozen.get();var quote=snapshot.view();var time=times.parse(proof.channel(),proof.rawTime());
        if (!"CHECKOUT".equals(quote.status()) || !proof.actorId().equals(snapshot.actorId())
                || !quote.targetPlanId().equals(pending.planId()) || !snapshot.offer().equals(pending.offer())
                || !snapshot.policy().equals(pending.policySnapshot()) || pending.paidAmount()!=quote.cashDueVnd()
                || pending.expectedAmount()!=quote.cashDueVnd()) return reconcile(pending);
        if (time.isEmpty()) return reconcile(pending,ReconciliationReason.TIME_UNPROVEN);
        if (time.get().at().isAfter(proof.receivedAt()) || time.get().at().isBefore(proof.dispatchedAt())) return reconcile(pending,ReconciliationReason.TIMING);
        var current=basis.availableCoverage(pending.farmId(),quote.quotedAt());
        if (current.isEmpty() || !current.get().equals(snapshot.sources())
                || !credits.held(pending.farmId(),quote.id(),snapshot.fingerprint(),quote.existingCreditReservedVnd(),quote.paymentDeadline())) return reconcile(pending);
        var active=subscriptions.lockActive(pending.farmId());
        if (active.size()!=1 || active.getFirst().defaultPlan() || !active.getFirst().planId().equals(snapshot.sources().getFirst().planId())) return reconcile(pending);
        Instant appliedAt=clock.instant().truncatedTo(ChronoUnit.MICROS);
        final UpgradeApplicationPolicy.Application application;
        final long expectedBalance;
        try {
            application=timing.evaluate(quote,snapshot.offer().price().longValueExact(),new UpgradeApplicationPolicy.ObservedPayment(time.get().at()),appliedAt);
            expectedBalance=Math.addExact(Math.subtractExact(Math.addExact(credits.balance(pending.farmId()).totalVnd(),quote.generatedCreditVnd()),
                    quote.targetCostVnd()-quote.cashDueVnd()),application.delayCreditVnd());
            if (expectedBalance<0 || expectedBalance>MAX_SAFE_PUBLIC_VND) return reconcile(pending);
        } catch (AppException | ArithmeticException invalid) { return reconcile(pending,ReconciliationReason.TIMING); }
        // All fallible business validation precedes money/rights mutations. Storage failures roll back and remain retryable.
        for (var source:quote.sources()) credits.credit(pending.farmId(),"convert:"+quote.id()+":"+source.termId(),snapshot.fingerprint(),source.termId(),source.unusedVnd());
        credits.consumeConverted(pending.farmId(),quote.id(),snapshot.fingerprint(),Math.min(quote.targetCostVnd(),quote.generatedCreditVnd()),quote.existingCreditReservedVnd());
        if (application.delayCreditVnd()>0) credits.compensateDelay(pending.farmId(),quote.id(),snapshot.fingerprint(),application.delayCreditVnd());
        long balance=credits.balance(pending.farmId()).totalVnd();
        if (balance!=expectedBalance) throw new IllegalStateException("Upgrade credit accounting changed under the farm lock");
        var funding=new UpgradeApplicationRepository.CashFunding(pending.orderId(),pending.settlementId(),pending.eventId(),pending.paidAmount(),
                time.get().at(),proof.rawTime(),time.get().zone());
        var result=applications.applyCash(snapshot,snapshot.actorId(),application,balance,funding);
        for (UUID cancellation:subscriptions.supersedeCancellations(Timestamp.from(appliedAt),pending.farmId())) {
            lifecycle.cancellationResolved(pending.farmId(),cancellation,"SUPERSEDED",subscriptions.cancellationEffectiveAt(cancellation).toInstant());
        }
        quotes.cashApplied(pending.farmId(),quote.id(),pending.orderId());
        Instant finished=clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Timely-paid work may pass the quote deadline, never the fixed service end while a writer waits.
        if (finished.isBefore(result.effectiveAt()) || !finished.isBefore(result.expiresAt())) {
            throw new AppException(ErrorCode.CONFLICT,"Upgrade application crossed its service boundary; retry settlement");
        }
        return Optional.of(result);
    }

    private Optional<UpgradeApplicationDto> reconcile(PendingSettlement pending) {
        return reconcile(pending,ReconciliationReason.BINDING);
    }

    private Optional<UpgradeApplicationDto> reconcile(PendingSettlement pending,ReconciliationReason reason) {
        payments.reconcile(pending.farmId(),pending.orderId(),reason);return Optional.empty();
    }

    public void defer(PendingSettlement pending) { payments.reconcile(pending.farmId(),pending.orderId(),ReconciliationReason.FARM); }
}
