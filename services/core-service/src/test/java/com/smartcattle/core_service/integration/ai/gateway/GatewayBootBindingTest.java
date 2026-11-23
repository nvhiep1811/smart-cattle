package com.smartcattle.core_service.integration.ai.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Boot duration conversion against current production wiring; no provider credentials or calls. */
class GatewayBootBindingTest {
    @Configuration(proxyBeanMethods = false)
    static class Meters {
        @Bean MeterRegistry meters() { return new SimpleMeterRegistry(); }
    }

    @ParameterizedTest @ValueSource(strings = {"DEFAULTS", "SHORT_FORM", "ISO_8601"})
    void actualBootBindsDefaultGeminiRouteWithoutATestConverter(String format) {
        var arguments = arguments();
        if (!"DEFAULTS".equals(format)) {
            arguments.add("--app.ai.gemini.request-timeout=" + ("SHORT_FORM".equals(format) ? "4s" : "PT4S"));
            arguments.add("--app.ai.gemini.max-concurrent-calls=4");
        }
        try (var context = application().run(arguments.toArray(String[]::new))) {
            Route route = context.getBean(Route.class);
            assertThat(route.provider()).isEqualTo(Provider.GEMINI);
            assertThat(route.timeout()).isEqualTo(Duration.ofSeconds("DEFAULTS".equals(format) ? 10 : 4));
            assertThat(route.maxConcurrentCalls()).isEqualTo("DEFAULTS".equals(format) ? 8 : 4);
            assertThat(context.getBean(AiGateway.class)).isInstanceOf(RoutingAiGateway.class);
            assertThat(context.getBean(SpringAiProviderModels.class)).isNotNull();
        }
    }

    @ParameterizedTest @ValueSource(strings = {"0s", "-1s", "11s"})
    void invalidDefaultTimeoutFailsBootBeforeAnyProviderIsCreated(String timeout) {
        var arguments = arguments();
        arguments.add("--app.ai.gemini.request-timeout=" + timeout);
        assertThatThrownBy(() -> {
            try (var ignored = application().run(arguments.toArray(String[]::new))) {
                throw new AssertionError("Unbounded timeout must fail startup");
            }
        }).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    private SpringApplication application() {
        var application = new SpringApplication(DefaultGeminiRouteConfiguration.class, Meters.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        return application;
    }

    private ArrayList<String> arguments() {
        return new ArrayList<>(List.of("--spring.config.location=optional:classpath:/gateway-retirement-isolated.properties",
                "--app.ai.gateway.enabled=false", "--GEMINI_API_KEY=", "--GEMINI_MODEL=retirement-fixture"));
    }
}
