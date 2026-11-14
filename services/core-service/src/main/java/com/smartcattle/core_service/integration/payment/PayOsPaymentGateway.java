package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.ObservedTransfer;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import java.util.Objects;
import java.util.List;

/** Adapts the existing transport without changing retries, credentials or provider HTTP behavior. */
public final class PayOsPaymentGateway implements PaymentGateway {
    private final String channel;
    private final PayOsClient createClient;
    private final PayOsQueryClient queryClient;

    public PayOsPaymentGateway(String channel, PayOsClient createClient, PayOsQueryClient queryClient) {
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new IllegalArgumentException("Invalid payOS merchant channel");
        }
        this.channel = channel;
        this.createClient = Objects.requireNonNull(createClient);
        this.queryClient = Objects.requireNonNull(queryClient);
    }

    @Override public String channel() { return channel; }

    @Override public PaymentLink create(CreateLink request) {
        var result = createClient.create(new PayOsClient.CreateLink(request.orderCode(), request.amount(),
                request.description(), request.cancelUrl(), request.returnUrl(), request.expiresAt()));
        return result == null ? null : new PaymentLink(result.orderCode(), result.amount(), result.paymentLinkId(),
                result.checkoutUrl(), result.qrCode());
    }

    @Override public Observation lookup(long orderCode, long expectedAmount) {
        var result = queryClient.lookup(orderCode, expectedAmount);
        return result == null ? null : new Observation(result.orderCode(), result.amount(), result.paymentLinkId(),
                result.status(), result.amountPaid(), result.amountRemaining(), result.reference(),
                result.transfers().stream().map(item -> new ObservedTransfer(item.amount(), item.reference(), item.transactionDateTime())).toList());
    }

    @Override public VerifiedPaymentEvent recoveredEvidence(Observation observation) {
        return PayOsPaymentEvidence.recovered(observation);
    }

    @Override public List<VerifiedPaymentEvent> recoveredTransfers(Observation observation) {
        return PayOsPaymentEvidence.recoveredTransfers(observation);
    }
}
