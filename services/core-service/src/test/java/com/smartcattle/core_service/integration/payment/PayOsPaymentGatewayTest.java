package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.*;
import java.net.URI;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayOsPaymentGatewayTest {
    @Test void adapterPreservesTheMerchantRequestAndProviderResponse() {
        AtomicReference<PayOsClient.CreateLink> sent = new AtomicReference<>();
        var gateway = new PayOsPaymentGateway("merchant-one", request -> {
            sent.set(request);
            return new PayOsClient.PaymentLink(request.orderCode(), request.amount(), "link",
                    URI.create("https://pay.payos.vn/web/link"), "qr");
        }, (code, amount) -> new PayOsQueryClient.Observation(code, amount, "link", "PENDING", 0, amount));
        var request = new CreateLink(42, 10000, "SMARTCATT", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"), Instant.parse("2026-10-18T12:00:00Z"));
        PaymentLink result = gateway.create(request);
        assertThat(result).isEqualTo(new PaymentLink(42, 10000, "link", URI.create("https://pay.payos.vn/web/link"), "qr"));
        assertThat(sent.get()).isEqualTo(new PayOsClient.CreateLink(42, 10000, "SMARTCATT",
                URI.create("https://app.example/cancel"), URI.create("https://app.example/return"),
                Instant.parse("2026-10-18T12:00:00Z")));
        assertThat(gateway.lookup(42, 10000)).isEqualTo(new Observation(42, 10000, "link", "PENDING", 0, 10000));
    }

    @Test void recoveryRetainsTheHistoricalHashAndDoesNotAdmitPartialOrMissingEvidence() {
        Observation paid = new Observation(42, 10000, "link", "PAID", 10000, 0, "ref");
        var recovered = PayOsPaymentEvidence.recovered(paid);
        assertThat(recovered).isEqualTo(new VerifiedPaymentEvent(42, 10000, "VND", "link", "ref", "00", true,
                null, "0db8b4851246380bbfa6aa437e281eade9b24a64c25756223762a06d4b8f9f8b"));
        for (Observation invalid : new Observation[]{null,
                new Observation(42, 10000, "link", "PAID", 9000, 1000, "ref"),
                new Observation(42, 10000, "link", "PAID", 10000, 1, "ref"),
                new Observation(42, 10000, "link", "PENDING", 10000, 0, "ref"),
                new Observation(42, 10000, "link", "PAID", 10000, 0, null),
                new Observation(42, 10000, "", "PAID", 10000, 0, "ref"),
                new Observation(0, 10000, "link", "PAID", 10000, 0, "ref")}) {
            assertThatThrownBy(() -> PayOsPaymentEvidence.recovered(invalid)).isInstanceOf(AppException.class);
        }
    }

    @Test void normalizationUsesTheSignedProviderCodeRatherThanAnUntrustedSuccessFlag() {
        var rejected = new PayOsWebhook(42, 10000, "VND", "link", "ref", "01", true, "provider-time", "a".repeat(64));
        var result = PayOsPaymentEvidence.webhook(rejected);
        assertThat(result.success()).isFalse();
        assertThat(result.providerCode()).isEqualTo("01");
        assertThat(result.transactionDateTime()).isEqualTo("provider-time");
        assertThat(result.eventHash()).isEqualTo("a".repeat(64));
    }
}
