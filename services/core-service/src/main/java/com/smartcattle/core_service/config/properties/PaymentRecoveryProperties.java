package com.smartcattle.core_service.config.properties;

import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.payments.recovery")
public record PaymentRecoveryProperties(
        @DefaultValue("25") int batchSize,
        @DefaultValue("8") int maxAttempts,
        @DefaultValue("30s") Duration initialBackoff,
        @DefaultValue("6h") Duration maxBackoff,
        @DefaultValue("2m") Duration lease,
        @DefaultValue("30s") Duration dispatchGrace) {
    public PaymentRecoveryProperties {
        new PaymentRecoveryPolicy(maxAttempts, initialBackoff, maxBackoff);
        if (batchSize < 1 || batchSize > 100 || lease == null || dispatchGrace == null
                || lease.compareTo(Duration.ofSeconds(10)) < 0 || lease.compareTo(Duration.ofMinutes(10)) > 0
                || dispatchGrace.compareTo(Duration.ofSeconds(1)) < 0 || dispatchGrace.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("Invalid payment recovery batch, lease or dispatch grace");
        }
    }
    public PaymentRecoveryPolicy policy() { return new PaymentRecoveryPolicy(maxAttempts, initialBackoff, maxBackoff); }
}
