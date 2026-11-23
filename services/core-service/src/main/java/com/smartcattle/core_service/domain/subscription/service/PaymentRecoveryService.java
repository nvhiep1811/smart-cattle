package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.PayOsReconciliationProperties;
import com.smartcattle.core_service.config.properties.PaymentRecoveryProperties;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Claim;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.repository.PaymentDispatchRepository;
import com.smartcattle.core_service.domain.subscription.repository.PaymentRecoveryRepository;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeCheckoutService;
import com.smartcattle.core_service.domain.subscription.upgrade.SubscriptionUpgradeProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Trusted system work only: never borrows an owner's security context or performs provider HTTP. */
@Service
@RequiredArgsConstructor
public class PaymentRecoveryService {
    private final PaymentRecoveryRepository recovery;
    private final PaymentDispatchRepository dispatches;
    private final PaymentSettlementService settlements;
    private final PaymentRecoveryProperties settings;
    private final PayOsReconciliationProperties reconciliation;
    private final MeterRegistry metrics;
    private final UpgradeCheckoutService upgrades;
    private final SubscriptionUpgradeProperties upgradeSettings;

    public List<Candidate> candidates(Kind kind) {
        return recovery.candidates(kind, settings.batchSize(), settings.dispatchGrace(), reconciliation.minInterval(),upgradeSettings.enabled());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public Optional<Claim> claim(Candidate candidate) {
        recovery.lockOrder(candidate);
        if (!recovery.eligible(candidate, settings.dispatchGrace(), reconciliation.minInterval(),upgradeSettings.enabled())) return Optional.empty();
        var attempt = recovery.lockAttempt(candidate);
        if (settings.policy().exhausted(attempt.count())) {
            park(candidate, "Automated retry budget exhausted, including abandoned leases");
            return Optional.empty();
        }
        int number = attempt.count() + 1;
        UUID token = recovery.claim(candidate, settings.lease(), settings.policy().delay(number));
        Ticket ticket = null;
        if (candidate.kind() == Kind.RECONCILIATION) {
            try {
                ticket = dispatches.read(candidate.farmId(), candidate.orderId());
                if (ticket.request() == null || ticket.request().orderCode() < 1 || ticket.request().amount() < 1) {
                    park(candidate, "Stored payment request requires operator review");
                    return Optional.empty();
                }
            } catch (RuntimeException malformed) {
                // Do not roll back the claim and let one corrupt old row monopolize every batch.
                park(candidate, "Stored payment dispatch cannot be decoded; operator review required");
                return Optional.empty();
            }
        }
        return Optional.of(new Claim(candidate, token, number, ticket));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public boolean observed(Claim claim, Observation observation, VerifiedPaymentEvent evidence) {
        return observed(claim, observation, evidence, List.of());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public boolean observed(Claim claim, Observation observation, VerifiedPaymentEvent evidence,
                            List<VerifiedPaymentEvent> transfers) {
        var candidate = claim.candidate();
        recovery.lockOrder(candidate);
        recovery.lockAttempt(candidate);
        if (!recovery.current(claim)) return false;
        Ticket stored = dispatches.read(candidate.farmId(), candidate.orderId());
        if (!Objects.equals(stored.token(), claim.ticket().token())
                || !Objects.equals(stored.channel(), claim.ticket().channel())) {
            park(candidate, "Stored payment identity changed while lookup was in flight");
            return false;
        }
        validate(stored, observation, evidence);
        validateTransfers(observation, transfers);
        dispatches.recordObservation(stored, observation);
        if ("PAID".equals(observation.status()) && evidence == null) {
            // Each authenticated individual fact retains its own amount/reference and existing duplicate guards.
            // Partial amounts remain REJECTED by exact-order settlement and are available for manual refund;
            // never turn the link's aggregate amount into one bank event.
            for (var transfer : transfers) settlements.accept(stored.channel(), transfer);
            park(candidate, "Paid provider aggregate does not prove one transfer; reconcile individual evidence and manual refunds");
            return true;
        }
        upgrades.releaseResolved(candidate.farmId(), candidate.orderId());
        if (evidence != null) {
            var result = settlements.accept(stored.channel(), evidence);
            if (!Set.of("VERIFIED", "APPLIED").contains(result.state())) {
                park(candidate, "Recovered payment evidence requires operator review");
                return true;
            }
            recovery.complete(candidate);
        } else if (Set.of("CANCELLED", "EXPIRED", "FAILED").contains(observation.status())
                && observation.amountPaid() == 0 && observation.amountRemaining() == observation.amount()) {
            // Checkout resolution releases the purchasing flow, not the late-payment recovery obligation.
            // Keep bounded automated checks; exhaustion stays visible/requeueable to an operator.
            defer(claim, "Unpaid checkout resolved; bounded late-payment checks remain pending");
        } else {
            defer(claim, "Payment is not yet fully settled");
        }
        return true;
    }

    private void validateTransfers(Observation observation, List<VerifiedPaymentEvent> transfers) {
        if (transfers == null) throw new AppException(ErrorCode.CONFLICT);
        var references = new HashSet<String>();
        for (var transfer : transfers) {
            if (transfer == null || !"PAID".equals(observation.status()) || !transfer.success()
                    || !"00".equals(transfer.providerCode()) || !"VND".equals(transfer.currency())
                    || transfer.orderCode() != observation.orderCode() || transfer.amount() < 1
                    || transfer.amount() > 9_007_199_254_740_991L
                    || !Objects.equals(transfer.paymentLinkId(), observation.paymentLinkId())
                    || transfer.reference() == null || transfer.reference().isBlank()
                    || transfer.reference().length() > 128 || !references.add(transfer.reference())) {
                throw new AppException(ErrorCode.CONFLICT, "Lookup transfer does not match its authenticated observation");
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public boolean settle(Claim claim) {
        var candidate = claim.candidate();
        recovery.lockOrder(candidate);
        if (paused(candidate)) return false; // Keep an existing claim/evidence intact; its lease may expire normally.
        recovery.lockAttempt(candidate);
        if (!recovery.current(claim)) return false;
        var result = settlements.apply(candidate.eventId());
        if ("APPLIED".equals(result.state())) recovery.complete(candidate);
        else park(candidate, "Settlement is not eligible for automated entitlement application");
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public void failed(Claim claim, String reason) {
        var candidate = claim.candidate();
        recovery.lockOrder(candidate);
        if (paused(candidate)) return;
        recovery.lockAttempt(candidate);
        if (!recovery.current(claim)) return;
        if (candidate.kind() == Kind.SETTLEMENT) settlements.markRetryable(candidate.eventId(), reason);
        defer(claim, reason);
    }

    private boolean paused(Candidate candidate) {
        return candidate.kind()==Kind.SETTLEMENT && !upgradeSettings.enabled() && recovery.upgrade(candidate);
    }

    private void defer(Claim claim, String reason) {
        if (settings.policy().exhausted(claim.attempt())) park(claim.candidate(), reason);
        else recovery.retry(claim.candidate(), settings.policy().delay(claim.attempt()), reason);
    }

    private void park(Candidate candidate, String reason) {
        recovery.park(candidate, reason);
        metrics.counter("smartcattle.payment.recovery", "kind", candidate.kind().name(), "outcome", "operator_needed").increment();
    }

    private void validate(Ticket stored, Observation observation, VerifiedPaymentEvent evidence) {
        if (observation == null || stored.request() == null
                || observation.orderCode() != stored.request().orderCode() || observation.amount() != stored.request().amount()
                || observation.paymentLinkId() == null || observation.paymentLinkId().isBlank()
                || observation.status() == null
                || !Set.of("PENDING", "PROCESSING", "UNDERPAID", "PAID", "CANCELLED", "EXPIRED", "FAILED").contains(observation.status())
                || observation.amountPaid() < 0 || observation.amountRemaining() < 0
                || (stored.link() != null && !stored.link().paymentLinkId().equals(observation.paymentLinkId()))) {
            throw new AppException(ErrorCode.CONFLICT, "Provider observation does not match stored payment identity");
        }
        if ("PAID".equals(observation.status())) {
            // A signed aggregate may be retained for an operator, never promoted to an individual bank transfer.
            if (evidence == null && (observation.reference() == null || observation.reference().isBlank())) return;
            if (evidence == null || !evidence.success() || !"VND".equals(evidence.currency())
                    || observation.amountPaid() != observation.amount() || observation.amountRemaining() != 0
                    || evidence.orderCode() != observation.orderCode() || evidence.amount() != observation.amount()
                    || !Objects.equals(evidence.paymentLinkId(), observation.paymentLinkId())
                    || observation.reference() == null || observation.reference().isBlank()
                    || !Objects.equals(evidence.reference(), observation.reference())) {
                throw new AppException(ErrorCode.CONFLICT, "Recovered payment is not fully settled evidence");
            }
        } else if (evidence != null) {
            throw new AppException(ErrorCode.CONFLICT, "Unpaid observation cannot authorize a settlement");
        }
    }
}
