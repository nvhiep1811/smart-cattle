package com.smartcattle.core_service.domain.subscription.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.*;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentGatewayRegistryTest {
    @Test void disabledAndUnknownChannelsAreUnavailableRatherThanFallingBack() {
        var disabled = new PaymentGatewayRegistry(List.of(), "payos-default");
        assertUnavailable(disabled::checkout);
        var gateway = gateway("merchant-one");
        var configured = new PaymentGatewayRegistry(List.of(gateway), "merchant-one");
        assertThat(configured.checkout()).isSameAs(gateway);
        assertThat(configured.require("merchant-one")).isSameAs(gateway);
        assertUnavailable(() -> configured.require("merchant-one-previous"));
        assertUnavailable(() -> configured.require("MERCHANT-ONE"));
        assertUnavailable(() -> configured.require(null));
    }

    @Test void duplicateAndInvalidChannelBindingsFailBeforeAnyPaymentCanBeDispatched() {
        assertThatThrownBy(() -> new PaymentGatewayRegistry(List.of(gateway("one"), gateway("one")), "one"))
                .isInstanceOf(IllegalArgumentException.class);
        for (String invalid : List.of("", " ", "merchant/foreign", "x".repeat(129))) {
            assertThatThrownBy(() -> new PaymentGatewayRegistry(List.of(gateway(invalid)), "one"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    static PaymentGateway gateway(String channel) {
        return new PaymentGateway() {
            public String channel() { return channel; }
            public PaymentLink create(CreateLink request) { throw new AssertionError("No provider I/O expected"); }
            public Observation lookup(long code, long amount) { throw new AssertionError("No provider I/O expected"); }
            public VerifiedPaymentEvent recoveredEvidence(Observation observation) { throw new AssertionError("No evidence expected"); }
        };
    }

    private void assertUnavailable(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }
}
