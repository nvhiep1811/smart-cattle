package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.config.properties.PayOsProperties;
import com.smartcattle.core_service.config.properties.PayOsReconciliationProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Creates the provider transport only after an explicit merchant configuration. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({PayOsProperties.class, PayOsReconciliationProperties.class})
public class PayOsConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public HttpPayOsClient payOsClient(PayOsProperties properties) {
        return new HttpPayOsClient(properties.transportSettings());
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PaymentDispatchCoordinator paymentDispatchCoordinator(PaymentDispatchService ledger,
            HttpPayOsClient client, PayOsProperties properties) {
        return new PaymentDispatchCoordinator(ledger, client, properties.channel(), properties.cancelUri(), properties.returnUri());
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PaymentReconciliationCoordinator paymentReconciliationCoordinator(PaymentDispatchService ledger,
            HttpPayOsClient client, PaymentSettlementService settlements) {
        return new PaymentReconciliationCoordinator(ledger, client, settlements);
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PayOsWebhookVerifier payOsWebhookVerifier(ObjectMapper objectMapper, PayOsProperties properties) {
        return new PayOsWebhookVerifier(objectMapper, properties.checksumKey());
    }
}
