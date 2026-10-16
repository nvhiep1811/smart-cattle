package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.payment.PayOsClient;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.net.URI;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Coordinates owner-scoped dispatch after the durable intent has committed. */
public final class PaymentDispatchCoordinator {
    private final PaymentDispatchService ledger;
    private final PayOsClient provider;
    private final String channel;
    private final URI cancelUrl;
    private final URI returnUrl;
    public PaymentDispatchCoordinator(PaymentDispatchService ledger, PayOsClient provider, String channel,
                                      URI cancelUrl, URI returnUrl) {
        this.ledger = ledger; this.provider = provider; this.channel = channel;
        this.cancelUrl = cancelUrl; this.returnUrl = returnUrl;
    }

    public Ticket dispatch(UUID farm, UUID order) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment dispatch must run outside caller transaction");
        }
        var ticket = ledger.begin(farm, order, channel, cancelUrl, returnUrl);
        if (!ticket.send()) return ticket;
        PayOsClient.PaymentLink result;
        try { result = provider.create(ticket.request()); }
        catch (RuntimeException failure) { return ledger.uncertain(ticket); }
        // If persistence fails, the committed CREATING intent remains for reconciliation, never a fresh create.
        return ledger.complete(ticket, result);
    }
}
