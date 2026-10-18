package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Performs read-only provider recovery before optionally handing verified evidence to settlement. */
public final class PaymentReconciliationCoordinator {
    private final PaymentDispatchService ledger;
    private final PaymentGatewayRegistry gateways;
    private final PaymentSettlementService settlements;

    public PaymentReconciliationCoordinator(PaymentDispatchService ledger, PaymentGatewayRegistry gateways) {
        this(ledger, gateways, null);
    }

    public PaymentReconciliationCoordinator(PaymentDispatchService ledger, PaymentGatewayRegistry gateways,
                                            PaymentSettlementService settlements) {
        this.ledger = ledger;
        this.gateways = gateways;
        this.settlements = settlements;
    }

    public Ticket reconcile(UUID farm, UUID order) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment reconciliation must run outside caller transaction");
        }
        Ticket ticket = ledger.beginReconciliation(farm, order);
        // A retired merchant is unavailable, never an unknown observation from the new default merchant.
        var provider = gateways.require(ticket.channel());
        Observation observation;
        try {
            observation = provider.lookup(ticket.request().orderCode(), ticket.request().amount());
        } catch (RuntimeException unknown) {
            return ledger.recordUnknownObservation(ticket);
        }
        Ticket recorded = ledger.recordObservation(ticket, observation);
        if (settlements != null && "PAID".equals(observation.status()) && observation.reference() != null) {
            settlements.accept(ticket.channel(), provider.recoveredEvidence(observation));
        }
        return recorded;
    }
}
