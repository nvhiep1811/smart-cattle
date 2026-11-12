package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.GatewayActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GatewayAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GatewayAgentConfiguration;
import com.smartcattle.core_service.domain.agent.planning.GatewayIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayConfiguration;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayProperties;
import com.smartcattle.core_service.integration.ai.gateway.SpringAiProviderModels;
import com.smartcattle.core_service.integration.ai.gateway.AiProviderModelRegistry;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialConfiguration;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.gateway.DefaultGeminiRouteConfiguration;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Configuration;
import java.util.ArrayList;
import java.util.List;
import java.util.Base64;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AiGatewayConfigurationTest {
    @TempDir Path directory;
    @Test void byokStartupNeedsProtectedKeyringAndTenantAwareRoutingNotPlatformSecrets() throws Exception {
        Path file = directory.resolve("fixture-wrapping-key"); Files.writeString(file, Base64.getEncoder().encodeToString(new byte[32]));
        context.withPropertyValues(routes()).withPropertyValues("app.ai.credentials.enabled=true", "app.ai.credentials.active-key-id=current",
                "app.ai.credentials.key-files.current=" + file).withUserConfiguration(FarmAiCredentialConfiguration.class)
                .withBean(FarmAiRepository.class, () -> mock(FarmAiRepository.class))
                .withBean(AiInvocationCoordinator.class, () -> mock(AiInvocationCoordinator.class))
                .run(application -> assertThat(application).hasNotFailed().hasSingleBean(AiProviderModelRegistry.class));
    }
    @Configuration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackageClasses = AiGatewayProperties.class)
    static class ScannedProperties { }
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withPropertyValues("GEMINI_API_KEY=", "OPENAI_API_KEY=", "ANTHROPIC_API_KEY=", "DEEPSEEK_API_KEY=")
            .withInitializer(application -> application.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(AiGatewayConfiguration.class, GatewayAgentConfiguration.class,
                    DefaultGeminiRouteConfiguration.class, GeminiIntentDecoder.class, GeminiActionDraftDecoder.class,
                    GeminiAdviceDecoder.class, AgentAdviceGrounding.class)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

    @Test void applicationWidePropertiesScanDoesNotBindUnconfiguredRoutesWhenOff() {
        context.withUserConfiguration(ScannedProperties.class).withPropertyValues(
                "app.ai.gateway.enabled=false", "app.ai.gateway.routes.INTENT[0].provider=GEMINI",
                "app.ai.gateway.routes.INTENT[0].model=", "app.ai.gateway.routes.INTENT[0].timeout=PT8S",
                "app.ai.gateway.routes.INTENT[0].max-concurrent-calls=4").run(application -> {
            assertThat(application).hasNotFailed().doesNotHaveBean(AiGatewayProperties.class);
            assertThat(application.getBean(AgentIntentPlanner.class)).isInstanceOf(GatewayIntentPlanner.class);
        });
    }

    @Test void defaultOffDoesNotRequireAnyProviderKeyOrRegisterGateway() {
        context.run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(AiGateway.class).hasSingleBean(SpringAiProviderModels.class);
            assertThat(application.getBean(AgentIntentPlanner.class)).isInstanceOf(GatewayIntentPlanner.class);
            assertThat(application.getBean(AgentActionDraftPlanner.class)).isInstanceOf(GatewayActionDraftPlanner.class);
            assertThat(application.getBean(AgentAdviceGenerator.class)).isInstanceOf(GatewayAdviceGenerator.class);
            assertThatThrownBy(() -> application.getBean(AgentIntentPlanner.class).plan("Show barns"))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
        });
    }
    @Test void enabledWithoutRoutesFailsStartup() {
        context.withPropertyValues("app.ai.gateway.enabled=true").run(application -> assertThat(application).hasFailed());
    }
    @Test void enabledWithSelectedProviderKeyMissingFailsClosed() {
        context.withPropertyValues(routes()).run(application -> assertThat(application).hasFailed());
    }
    @Test void selectedProviderNeedsOnlyItsOwnKeyAndAllThreePrimarySeamsAreReplaced() {
        context.withPropertyValues(routes()).withPropertyValues("OPENAI_API_KEY=fixture-only-key").run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(AiGateway.class).hasSingleBean(SpringAiProviderModels.class);
            assertThat(application.getBean(AgentIntentPlanner.class)).isInstanceOf(GatewayIntentPlanner.class);
            assertThat(application.getBean(AgentActionDraftPlanner.class)).isInstanceOf(GatewayActionDraftPlanner.class);
            assertThat(application.getBean(AgentAdviceGenerator.class)).isInstanceOf(GatewayAdviceGenerator.class);
            // Startup constructs clients but performs no model request.
        });
    }
    @Test void duplicateProviderAndUnsafeModelNameAreRejected() {
        context.withPropertyValues(routes()).withPropertyValues("OPENAI_API_KEY=fixture-only-key",
                "app.ai.gateway.routes.INTENT[1].provider=OPENAI", "app.ai.gateway.routes.INTENT[1].model=another",
                "app.ai.gateway.routes.INTENT[1].timeout=PT1S", "app.ai.gateway.routes.INTENT[1].max-concurrent-calls=1")
                .run(application -> assertThat(application).hasFailed());
        context.withPropertyValues(routes()).withPropertyValues("OPENAI_API_KEY=fixture-only-key",
                "app.ai.gateway.routes.INTENT[0].model=bad model\nwith-control")
                .run(application -> assertThat(application).hasFailed());
    }
    private static String[] routes() {
        List<String> properties = new ArrayList<>(List.of("app.ai.gateway.enabled=true"));
        for (String capability : List.of("INTENT", "ACTION_DRAFT", "ADVICE")) {
            String prefix = "app.ai.gateway.routes." + capability + "[0].";
            properties.add(prefix + "provider=OPENAI"); properties.add(prefix + "model=fixture-model");
            properties.add(prefix + "timeout=PT1S"); properties.add(prefix + "max-concurrent-calls=1");
        }
        return properties.toArray(String[]::new);
    }
}
