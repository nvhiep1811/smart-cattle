package com.smartcattle.core_service.domain.subscription.gateway;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import java.util.List;

/** Configured merchant boundary for the current VND link-payment workflow, not settlement authority. */
public interface PaymentGateway {
    String channel();
    PaymentLink create(CreateLink request);
    Observation lookup(long orderCode, long expectedAmount);
    VerifiedPaymentEvent recoveredEvidence(Observation observation);
    /** Optional individual evidence from an authenticated lookup, never an aggregate settlement claim. */
    default List<VerifiedPaymentEvent> recoveredTransfers(Observation observation) { return List.of(); }

    /**
     * Asks the provider to stop accepting payment on this link. Never proof of anything: the caller decides from a
     * verified {@link #lookup} afterwards. Gateways without a cancel call keep the link until it expires.
     */
    default void cancel(long orderCode, long expectedAmount) {
        throw new UnsupportedOperationException("Provider link cancellation is not supported");
    }

    /**
     * The link a provider order is still paid through, rebuilt from a verified {@link #lookup} when the create response
     * was lost. Null when the provider cannot rebuild one; the order then waits for its link to expire.
     */
    default PaymentLink recoveredLink(Observation observation) {
        return null;
    }
}
