package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Claim;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded batches; each claim/finish commits independently and all provider calls are outside SQL transactions. */
@Service
@Slf4j
@RequiredArgsConstructor
public class PaymentRecoveryCoordinator {
    private final PaymentRecoveryService ledger;
    private final PaymentGatewayRegistry gateways;
    private final MeterRegistry metrics;

    public void scanReconciliations() { scan(Kind.RECONCILIATION); }
    public void scanSettlements() { scan(Kind.SETTLEMENT); }

    private void scan(Kind kind) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment recovery must run outside caller transaction");
        }
        for (var candidate : ledger.candidates(kind)) {
            Claim claim = null;
            try {
                claim = ledger.claim(candidate).orElse(null);
                if (claim == null) continue;
                boolean recorded;
                if (kind == Kind.SETTLEMENT) recorded = ledger.settle(claim);
                else {
                    var ticket = claim.ticket();
                    var provider = gateways.require(ticket.channel());
                    var observation = provider.lookup(ticket.request().orderCode(), ticket.request().amount());
                    var evidence = observation != null && "PAID".equals(observation.status())
                            && observation.reference() != null && !observation.reference().isBlank()
                            ? provider.recoveredEvidence(observation) : null;
                    recorded = ledger.observed(claim, observation, evidence, provider.recoveredTransfers(observation));
                }
                count(kind, recorded ? "recorded" : "stale");
            } catch (RuntimeException failure) {
                count(kind, "deferred");
                // Do not persist/log provider bodies, credentials, bank references or exception messages.
                log.warn("Payment recovery deferred for {} order {} ({})", kind, candidate.orderId(), failure.getClass().getSimpleName());
                if (claim != null) {
                    try {
                        ledger.failed(claim, "Payment recovery deferred; inspect stored evidence and provider availability");
                    } catch (RuntimeException journalFailure) {
                        count(kind, "journal_failure");
                        log.warn("Payment retry journal unavailable for {} order {}; lease will expire", kind, candidate.orderId());
                    }
                }
            }
        }
    }

    private void count(Kind kind, String outcome) {
        metrics.counter("smartcattle.payment.recovery", "kind", kind.name(), "outcome", outcome).increment();
    }
}
