package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiConfiguration;
import com.smartcattle.core_service.integration.ai.gemini.GeminiTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(application -> application.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(GeminiConfiguration.class, GeminiIntentPlanner.class, GeminiActionDraftPlanner.class,
                    GeminiAdviceGenerator.class, GeminiIntentDecoder.class, GeminiActionDraftDecoder.class,
                    GeminiAdviceDecoder.class, AgentAdviceGrounding.class)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withPropertyValues("GEMINI_API_KEY=test-key", "GEMINI_MODEL=test-model");

    @Test
    void springOwnsOneSharedTransportAndAdaptersCannotCloseIt() {
        AtomicReference<GeminiTransport> provider = new AtomicReference<>();
        context.run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(GeminiTransport.class);
            provider.set(application.getBean(GeminiTransport.class));
            application.getBean(GeminiIntentPlanner.class).close();
            application.getBean(GeminiActionDraftPlanner.class).close();
            application.getBean(GeminiAdviceGenerator.class).close();
            assertThat(provider.get().isConfigured()).isTrue();
        });
        assertThatThrownBy(() -> provider.get().generate("{}", 32, body -> body))
                .isInstanceOfSatisfying(AiProviderFailure.class,
                        failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
    }

    @Test
    void propertyBindingRejectsUnboundedRequestTimeoutBeforeCreatingClient() {
        context.withPropertyValues("app.ai.gemini.request-timeout=11s").run(application ->
                assertThat(application).hasFailed().getFailure()
                        .hasRootCauseInstanceOf(IllegalArgumentException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEFAULTS", "SHORT_FORM", "ISO_8601"})
    void actualBootBindsTimeoutsWithoutInstallingATestConverter(String format) {
        SpringApplication application = new SpringApplication(GeminiConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        List<String> arguments = new ArrayList<>(List.of(
                "--spring.config.location=optional:classpath:/gemini-isolated-test.properties",
                "--GEMINI_API_KEY=test-key", "--GEMINI_MODEL=test-model"));
        if (!"DEFAULTS".equals(format)) {
            arguments.add("--app.ai.gemini.connect-timeout=" + ("SHORT_FORM".equals(format) ? "2s" : "PT2S"));
            arguments.add("--app.ai.gemini.request-timeout=" + ("SHORT_FORM".equals(format) ? "4s" : "PT4S"));
            arguments.add("--app.ai.gemini.max-concurrent-calls=4");
        }
        GeminiTransport transport;
        // Real Boot lifecycle, no ApplicationContextRunner initializer, component scan or auto-configuration.
        try (var boot = application.run(arguments.toArray(String[]::new))) {
            transport = boot.getBean(GeminiTransport.class);
            assertThat(transport.isConfigured()).isTrue();
        }
        assertThatThrownBy(() -> transport.generate("{}", 32, body -> body))
                .isInstanceOfSatisfying(AiProviderFailure.class,
                        failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
    }
}
