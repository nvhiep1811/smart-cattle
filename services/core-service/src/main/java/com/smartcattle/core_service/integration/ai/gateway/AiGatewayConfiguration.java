package com.smartcattle.core_service.integration.ai.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AiGatewayProperties.class, AiPriceCatalogProperties.class})
@ConditionalOnProperty(name = "app.ai.gateway.enabled", havingValue = "true")
public class AiGatewayConfiguration {
    @Bean
    PlatformCredentialResolver platformCredentialResolver(Environment environment, AiGatewayProperties properties) {
        var resolver = new PlatformCredentialResolver(environment); properties.validate(resolver); return resolver;
    }
    @Bean(destroyMethod = "close")
    SpringAiProviderModels springAiProviderModels(PlatformCredentialResolver credentials, AiGatewayProperties properties) {
        return new SpringAiProviderModels(credentials, properties.getRoutes().values().stream().flatMap(list -> list.stream()).distinct().toList());
    }
    @Bean
    AiAttemptObserver aiAttemptObserver(MeterRegistry registry, AiPriceCatalogProperties pricing) {
        return new AiGatewayTelemetry(registry, pricing, Clock.systemUTC());
    }
    @Bean(destroyMethod = "close")
    RoutingAiGateway routingAiGateway(AiGatewayProperties properties, SpringAiProviderModels models, AiAttemptObserver observer) {
        return new RoutingAiGateway(properties.getRoutes(), properties.getOverallTimeout(), properties.isFailoverEnabled(), models, observer);
    }
}
