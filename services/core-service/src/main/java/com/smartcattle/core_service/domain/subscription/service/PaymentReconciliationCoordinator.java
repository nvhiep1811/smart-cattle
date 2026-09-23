package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import java.util.UUID;

/** Performs read-only provider recovery before optionally handing verified evidence to settlement. */
public final class PaymentReconciliationCoordinator {
    private final PaymentDispatchService ledger;
    private final PayOsQueryClient provider;
    private final PaymentSettlementService settlements;

    public PaymentReconciliationCoordinator(PaymentDispatchService ledger, PayOsQueryClient provider) {
        this(ledger, provider, null);
    }

    public PaymentReconciliationCoordinator(PaymentDispatchService ledger, PayOsQueryClient provider,
                                            PaymentSettlementService settlements) {
        this.ledger = ledger;
        this.provider = provider;
        this.settlements = settlements;
    }

    public PaymentDispatchService.Ticket reconcile(UUID farm, UUID order) {
        PaymentDispatchService.Ticket ticket = ledger.beginReconciliation(farm, order);
        PayOsQueryClient.Observation observation;
        try {
            observation = provider.lookup(ticket.request().orderCode(), ticket.request().amount());
        } catch (RuntimeException unknown) {
            return ledger.recordUnknownObservation(ticket);
        }
        PaymentDispatchService.Ticket recorded = ledger.recordObservation(ticket, observation);
        if (settlements != null && "PAID".equals(observation.status()) && observation.reference() != null) {
            settlements.acceptRecovery(ticket.channel(), observation);
        }
        return recorded;
    }
}
