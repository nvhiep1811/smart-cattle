package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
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
        return observe(ticket, gateways.require(ticket.channel()));
    }

    /**
     * The owner stops an order paid for by mistake. The provider cancel is only a request: whether the order ended is
     * decided by the verified lookup after it, so a payment that arrived meanwhile is still settled, never dropped.
     * Returns null when the order ended without the provider (never dispatched, or already ended).
     */
    public Ticket cancel(UUID farm, UUID order) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment cancellation must run outside caller transaction");
        }
        Ticket ticket = ledger.beginCancellation(farm, order);
        if (ticket == null) return null;
        var provider = gateways.require(ticket.channel());
        try {
            provider.cancel(ticket.request().orderCode(), ticket.request().amount());
        } catch (RuntimeException ignored) {
            // Unsupported, refused (already paid) or unreachable: the lookup below tells which.
        }
        return observe(ticket, provider);
    }

    private Ticket observe(Ticket ticket, PaymentGateway provider) {
        Observation observation;
        try {
            observation = provider.lookup(ticket.request().orderCode(), ticket.request().amount());
        } catch (RuntimeException unknown) {
            return ledger.recordUnknownObservation(ticket);
        }
        Ticket recorded = ledger.recordObservation(ticket, observation);
        if ("RECONCILIATION_REQUIRED".equals(recorded.status()) && "PENDING".equals(observation.status())) {
            // The create response was lost but the provider still holds the link: pay through it, don't wait out expiry.
            PaymentLink link = provider.recoveredLink(observation);
            if (link != null) recorded = ledger.recoverLink(ticket, link);
        }
        if (settlements != null && "PAID".equals(observation.status()) && observation.reference() != null) {
            settlements.accept(ticket.channel(), provider.recoveredEvidence(observation));
        }
        return recorded;
    }
}
