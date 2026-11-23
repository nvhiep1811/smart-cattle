package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.ObservedTransfer;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import java.net.URI;
import java.util.Objects;
import java.util.List;

/** Adapts the existing transport without changing retries, credentials or provider HTTP behavior. */
public final class PayOsPaymentGateway implements PaymentGateway {
    private final String channel;
    private final PayOsClient createClient;
    private final PayOsQueryClient queryClient;
    private final PayOsCancelClient cancelClient;

    public PayOsPaymentGateway(String channel, PayOsClient createClient, PayOsQueryClient queryClient) {
        this(channel, createClient, queryClient, null);
    }

    public PayOsPaymentGateway(String channel, PayOsClient createClient, PayOsQueryClient queryClient,
                               PayOsCancelClient cancelClient) {
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new IllegalArgumentException("Invalid payOS merchant channel");
        }
        this.channel = channel;
        this.createClient = Objects.requireNonNull(createClient);
        this.queryClient = Objects.requireNonNull(queryClient);
        this.cancelClient = cancelClient;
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

    @Override public void cancel(long orderCode, long expectedAmount) {
        if (cancelClient == null) PaymentGateway.super.cancel(orderCode, expectedAmount);
        else cancelClient.cancel(orderCode, expectedAmount);
    }

    @Override public VerifiedPaymentEvent recoveredEvidence(Observation observation) {
        return PayOsPaymentEvidence.recovered(observation);
    }

    @Override public List<VerifiedPaymentEvent> recoveredTransfers(Observation observation) {
        return PayOsPaymentEvidence.recoveredTransfers(observation);
    }

    @Override public PaymentLink recoveredLink(Observation observation) {
        return checkoutOf(observation);
    }

    /**
     * payOS serves every link at pay.payos.vn/web/{paymentLinkId}, the same page a create response points to. A lookup
     * carries no QR text, so the payer scans the QR on that page.
     */
    public static PaymentLink checkoutOf(Observation observation) {
        if (observation == null || observation.paymentLinkId() == null
                || !observation.paymentLinkId().matches("[A-Za-z0-9_-]{1,128}")) return null;
        return new PaymentLink(observation.orderCode(), observation.amount(), observation.paymentLinkId(),
                URI.create("https://pay.payos.vn/web/" + observation.paymentLinkId()), null);
    }
}
