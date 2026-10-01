package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.integration.ai.VisionProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/** Loads the shipped YAML without ConfigData imports, real .env, stores or providers. */
class AiUsageWiringTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Bindings.class, AiUsageConfiguration.class)
            .withInitializer(context -> {
                try {
                    new YamlPropertySourceLoader().load("core-yaml", new ClassPathResource("application.yaml"))
                            .forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
                } catch (IOException failure) { throw new UncheckedIOException(failure); }
            });

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AiUsageProperties.class, VisionProperties.class, SubscriptionPolicyProperties.class})
    static class Bindings {}

    @Test void operatorTechnicalSettingsReachValidatedBeansAndKeepTheExistingCommercialMode() {
        runner.withPropertyValues("AI_USAGE_DEADLINE=PT12M", "AI_USAGE_POLL_DELAY=PT45S",
                "AI_USAGE_BATCH_SIZE=23", "AI_VISION_REQUESTS_PER_MINUTE=17",
                "SUBSCRIPTION_ENTITLEMENTS_MODE=observe").run(context -> {
            assertThat(context).hasNotFailed();
            var settings = context.getBean(AiUsageProperties.class);
            assertThat(settings.deadline()).isEqualTo(Duration.ofMinutes(12));
            assertThat(settings.pollDelay()).isEqualTo(Duration.ofSeconds(45));
            assertThat(settings.batchSize()).isEqualTo(23);
            assertThat(settings.visionRequestsPerMinute()).isEqualTo(17);
            assertThat(context.getBean(SubscriptionPolicyProperties.class).mode().name()).isEqualTo("OBSERVE");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"AI_USAGE_DEADLINE=PT0S", "AI_USAGE_DEADLINE=PT1M",
            "AI_USAGE_POLL_DELAY=PT9S", "AI_USAGE_BATCH_SIZE=0", "AI_VISION_REQUESTS_PER_MINUTE=0"})
    void startupRejectsUnsafeOperatorOverrides(String override) {
        runner.withPropertyValues(override).run(context -> assertThat(context).hasFailed());
    }
}
