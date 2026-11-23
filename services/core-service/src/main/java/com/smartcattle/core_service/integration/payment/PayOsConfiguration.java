package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.config.properties.PayOsProperties;
import com.smartcattle.core_service.config.properties.PayOsReconciliationProperties;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Creates the provider transport only after an explicit merchant configuration. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({PayOsProperties.class, PayOsReconciliationProperties.class})
public class PayOsConfiguration {
    @Bean
    public PaymentGatewayRegistry paymentGatewayRegistry(List<PaymentGateway> gateways, PayOsProperties properties) {
        return new PaymentGatewayRegistry(gateways, properties.channel());
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PayOsPaymentGateway payOsPaymentGateway(HttpPayOsClient client, PayOsProperties properties) {
        return new PayOsPaymentGateway(properties.channel(), client, client, client);
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public HttpPayOsClient payOsClient(PayOsProperties properties) {
        return new HttpPayOsClient(properties.transportSettings());
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PaymentDispatchCoordinator paymentDispatchCoordinator(PaymentDispatchService ledger,
            PaymentGatewayRegistry gateways, PayOsProperties properties) {
        return new PaymentDispatchCoordinator(ledger, gateways, properties.cancelUri(), properties.returnUri());
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PaymentReconciliationCoordinator paymentReconciliationCoordinator(PaymentDispatchService ledger,
            PaymentGatewayRegistry gateways, PaymentSettlementService settlements) {
        return new PaymentReconciliationCoordinator(ledger, gateways, settlements);
    }

    @Bean
    @ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
    public PayOsWebhookVerifier payOsWebhookVerifier(PayOsProperties properties) {
        return new PayOsWebhookVerifier(properties.checksumKey());
    }
}
