package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.config.properties.PaymentRecoveryProperties;
import com.smartcattle.core_service.config.properties.PayOsProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentRecoveryProperties.class)
public class PaymentRecoveryConfiguration {
    public PaymentRecoveryConfiguration(PaymentRecoveryProperties recovery, PayOsProperties provider) {
        if (provider.enabled() && recovery.lease().compareTo(provider.timeout()) <= 0) {
            throw new IllegalArgumentException("Payment recovery lease must exceed the provider request timeout");
        }
    }
}
