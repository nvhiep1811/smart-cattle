package com.smartcattle.core_service.integration.ai;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class VisionConfigurationTest {
    @Test void defaultContextProvidesDisabledClientAndClosesIt() {
        AtomicReference<VisionClient> reference = new AtomicReference<>();
        new ApplicationContextRunner().withUserConfiguration(VisionConfiguration.class).run(context -> {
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
