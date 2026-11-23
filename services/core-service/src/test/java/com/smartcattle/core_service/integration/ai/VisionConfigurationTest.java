package com.smartcattle.core_service.integration.ai;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class VisionConfigurationTest {
    @Test void gateRequirementBindsDespiteCompatibilityConstructor() {
        new ApplicationContextRunner().withUserConfiguration(VisionConfiguration.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues("app.ai.require-input-gate=true").run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(VisionProperties.class).requireInputGate()).isTrue();
            });
    }
    @Test void defaultContextProvidesDisabledClientAndClosesIt() {
        AtomicReference<VisionClient> reference = new AtomicReference<>();
        new ApplicationContextRunner().withUserConfiguration(VisionConfiguration.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(VisionClient.class);
            VisionClient client = context.getBean(VisionClient.class);
            reference.set(client);
            assertThatThrownBy(() -> client.diagnose(new byte[]{1}, "image/png"))
                .isInstanceOfSatisfying(VisionClientException.class,
                    e -> assertThat(e.reason()).isEqualTo(VisionClientException.Reason.NOT_CONFIGURED));
        });
        assertThatThrownBy(() -> reference.get().diagnose(new byte[]{1}, "image/png"))
            .isInstanceOfSatisfying(VisionClientException.class,
                e -> assertThat(e.reason()).isEqualTo(VisionClientException.Reason.UNAVAILABLE));
    }
}
