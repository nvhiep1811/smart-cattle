package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import com.smartcattle.core_service.integration.payment.PayOsPaymentGateway;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Synthetic domain-boundary fixtures only; no provider HTTP or public verification bypass. */
final class PaymentGatewayTestFixtures {
    private PaymentGatewayTestFixtures() {}

    static PaymentGatewayRegistry creating(String channel, Function<CreateLink, PaymentLink> create) {
        return registry(channel, create, (code, amount) -> { throw new AssertionError("Unexpected lookup"); });
    }

    static PaymentGatewayRegistry querying(String channel, BiFunction<Long, Long, Observation> query) {
        return registry(channel, request -> { throw new AssertionError("Unexpected create"); }, query);
    }

    static PaymentGatewayRegistry registry(String channel, Function<CreateLink, PaymentLink> create,
            BiFunction<Long, Long, Observation> query) {
        PaymentGateway gateway = new PaymentGateway() {
            @Override public String channel() { return channel; }
            @Override public PaymentLink create(CreateLink request) { return create.apply(request); }
            @Override public Observation lookup(long code, long amount) { return query.apply(code, amount); }
            @Override public VerifiedPaymentEvent recoveredEvidence(Observation observation) {
                return PayOsPaymentEvidence.recovered(observation);
            }
            @Override public PaymentLink recoveredLink(Observation observation) {
                return PayOsPaymentGateway.checkoutOf(observation);
            }
        };
        return new PaymentGatewayRegistry(List.of(gateway), channel);
    }

    static VerifiedPaymentEvent recovered(long code, long amount, String link, String reference) {
        return PayOsPaymentEvidence.recovered(new Observation(code, amount, link, "PAID", amount, 0, reference));
    }
}
