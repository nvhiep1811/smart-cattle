package com.smartcattle.core_service.integration.ai.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.beans.factory.ObjectProvider;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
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
        var resolver = new PlatformCredentialResolver(environment);
        properties.validate(resolver, !environment.getProperty("app.ai.credentials.enabled", Boolean.class, false));
        return resolver;
    }
    @Bean(destroyMethod = "close")
    SpringAiProviderModels springAiProviderModels(PlatformCredentialResolver credentials, AiGatewayProperties properties, Environment environment) {
        boolean byok = environment.getProperty("app.ai.credentials.enabled", Boolean.class, false);
        var routes = properties.getRoutes().values().stream().flatMap(list -> list.stream()).distinct()
                .filter(route -> {
                    if (!byok) return true;
                    try { credentials.resolve(route.provider()); return true; } catch (GatewayAttemptFailure missing) { return false; }
                }).toList();
        var endpoints = OpenAiEndpointOverride.endpoints(properties.getOpenaiBaseUrl());
        return endpoints == null ? new SpringAiProviderModels(credentials, routes) : new SpringAiProviderModels(credentials, routes, endpoints);
    }
    @Bean @ConditionalOnBean(AiInvocationCoordinator.class)
    AiCredentialResolver aiCredentialResolver(PlatformCredentialResolver platform, FarmAiRepository repository,
                                              AiInvocationCoordinator coordinator, FarmAiCredentialCipher cipher) {
        return new AiCredentialResolver(platform, repository, coordinator, cipher);
    }
    @Bean(destroyMethod="close") @ConditionalOnBean(AiInvocationCoordinator.class)
    AiProviderModelRegistry aiProviderModelRegistry(AiCredentialResolver credentials, SpringAiProviderModels models,
                                                    AiGatewayProperties properties) {
        return new AiProviderModelRegistry(credentials, models, OpenAiEndpointOverride.endpoints(properties.getOpenaiBaseUrl()));
    }
    @Bean
    AiAttemptObserver aiAttemptObserver(MeterRegistry registry, AiPriceCatalogProperties pricing) {
        return new AiGatewayTelemetry(registry, pricing, Clock.systemUTC());
    }
    @Bean(destroyMethod = "close")
    RoutingAiGateway routingAiGateway(AiGatewayProperties properties, SpringAiProviderModels models, AiAttemptObserver observer,
                                      ObjectProvider<AiProviderModelRegistry> registries, Environment environment) {
        var registry = registries.getIfAvailable();
        if (environment.getProperty("app.ai.credentials.enabled", Boolean.class, false) && registry == null)
            throw new IllegalStateException("BYOK requires tenant-aware Gateway");
        return new RoutingAiGateway(properties.getRoutes(), properties.getOverallTimeout(), properties.isFailoverEnabled(), registry == null ? models : registry, observer);
    }
}
