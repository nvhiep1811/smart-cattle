package com.smartcattle.core_service.domain.notifications.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.config.properties.PushDeliveryProperties;
import com.smartcattle.core_service.integration.push.PushSender;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.StaticMessageSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Bootstrap/lifecycle seam only: never invokes send or receipt IO. */
class NotificationPushConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Properties.class, NotificationPushConfiguration.class);
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PushDeliveryProperties.class)
    static class Properties {
        @Bean ObjectMapper mapper() { return new ObjectMapper(); }
        @Bean StaticMessageSource messages() { return new StaticMessageSource(); }
    }
    @Test void disabledByDefaultNeedsNoCredentialAndAllocatesNoHttpClient() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(HttpClient.class).doesNotHaveBean(PushSender.class));
    }
    @Test void enablingWithoutEnhancedAccessTokenFailsClosed() {
        runner.withPropertyValues("app.notifications.push.delivery.enabled=true").run(context -> assertThat(context).hasFailed());
    }
    @Test void enabledSenderHasBoundedTimeoutNoRedirectsAndClosesOwnedClient() throws Exception {
        var client = new AtomicReference<HttpClient>();
        runner.withPropertyValues("app.notifications.push.delivery.enabled=true", "app.notifications.push.delivery.access-token=synthetic-config-only")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PushSender.class).hasSingleBean(HttpClient.class);
                    client.set(context.getBean(HttpClient.class));
                    assertThat(client.get().followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
                    assertThat(client.get().connectTimeout()).contains(Duration.ofSeconds(10));
                });
        assertThat(client.get().awaitTermination(Duration.ofSeconds(5))).isTrue();
    }
}
