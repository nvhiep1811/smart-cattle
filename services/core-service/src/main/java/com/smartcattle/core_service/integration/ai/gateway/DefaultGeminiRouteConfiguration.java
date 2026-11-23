package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Capability;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Route;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Default platform Gemini route uses the same engine as explicit multi-provider routing. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.ai.gateway.enabled", havingValue = "false", matchIfMissing = true)
public class DefaultGeminiRouteConfiguration {
    @Bean PlatformCredentialResolver defaultPlatformCredentials(Environment environment) {
        return new PlatformCredentialResolver(environment);
    }

    @Bean Route defaultGeminiRoute(@Value("${GEMINI_MODEL:gemini-3.6-flash}") String model,
            @Value("${app.ai.gemini.request-timeout:PT10S}") Duration timeout,
            @Value("${app.ai.gemini.max-concurrent-calls:8}") int concurrency) {
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(10)) > 0)
            throw new IllegalArgumentException("Default Gemini timeout must be positive and at most ten seconds");
        return new Route(Provider.GEMINI, model, timeout, concurrency);
    }

    @Bean(destroyMethod = "close") SpringAiProviderModels defaultProviderModels(
            PlatformCredentialResolver credentials, Route defaultGeminiRoute) {
        List<Route> configured;
        try { credentials.resolve(Provider.GEMINI); configured = List.of(defaultGeminiRoute); }
        catch (GatewayAttemptFailure absent) { configured = List.of(); }
        return new SpringAiProviderModels(credentials, configured);
    }

    @Bean(destroyMethod = "close") RoutingAiGateway defaultAiGateway(Route defaultGeminiRoute,
            SpringAiProviderModels models, MeterRegistry meters) {
        var routes = new EnumMap<Capability, List<Route>>(Capability.class);
        for (var capability : Capability.values()) routes.put(capability, List.of(defaultGeminiRoute));
        return new RoutingAiGateway(routes, defaultGeminiRoute.timeout(), false, models,
                new AiGatewayTelemetry(meters, new AiPriceCatalogProperties(List.of()), Clock.systemUTC()));
    }
}
