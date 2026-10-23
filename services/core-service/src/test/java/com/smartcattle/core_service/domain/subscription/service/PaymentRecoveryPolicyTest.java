package com.smartcattle.core_service.domain.subscription.service;

import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentRecoveryPolicyTest {
    @Test void retriesAreExponentialAndCappedWithoutOverflow() {
        var policy = new PaymentRecoveryPolicy(8, Duration.ofSeconds(30), Duration.ofHours(6));
        assertThat(policy.delay(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.delay(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(policy.delay(4)).isEqualTo(Duration.ofSeconds(240));
        assertThat(policy.delay(Integer.MAX_VALUE)).isEqualTo(Duration.ofHours(6));
    }

    @Test void lastAutomatedAttemptRequiresOperatorButDoesNotEraseObligation() {
        var policy = new PaymentRecoveryPolicy(3, Duration.ofSeconds(10), Duration.ofMinutes(1));
        assertThat(policy.exhausted(2)).isFalse();
        assertThat(policy.exhausted(3)).isTrue();
        assertThat(policy.exhausted(4)).isTrue();
    }

    @Test void zeroOrUnboundedRetryParametersAreRejected() {
        assertThatThrownBy(() -> new PaymentRecoveryPolicy(0, Duration.ofSeconds(1), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentRecoveryPolicy(101, Duration.ofSeconds(1), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentRecoveryPolicy(3, Duration.ZERO, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaymentRecoveryPolicy(3, Duration.ofHours(2), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
