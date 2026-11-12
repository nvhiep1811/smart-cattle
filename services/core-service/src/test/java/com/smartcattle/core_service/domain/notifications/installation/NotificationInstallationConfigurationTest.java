package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.config.properties.PushNotificationProperties;
import com.smartcattle.core_service.integration.push.PushSender;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationInstallationConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, NotificationInstallationConfiguration.class);
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PushNotificationProperties.class)
    static class Properties { }

    @Test void defaultDisabledStartsWithoutEncryptionKeyOrProviderBean() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(InstallationTokenCipher.class);
            assertThat(context.getBean(PushNotificationProperties.class).registrationEnabled()).isFalse();
        });
    }
    @Test void enabledRegistryCannotStartWithMissingProjectOrKey() {
        runner.withPropertyValues("app.notifications.push.registration-enabled=true").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.notifications.push.registration-enabled=true", "app.notifications.push.project-id=" + UUID.randomUUID())
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void validRegistryConfigurationDoesNotCreateAnOutboundPushSender() {
        runner.withPropertyValues("app.notifications.push.registration-enabled=true",
                "app.notifications.push.project-id=10000000-0000-0000-0000-000000000001",
                "app.notifications.push.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=").run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(InstallationTokenCipher.class)
                            .doesNotHaveBean(PushSender.class);
                });
    }
    @Test void deliveryCanReadExistingEncryptedBindingsWhenNewRegistrationIsDisabled() {
        runner.withPropertyValues("app.notifications.push.delivery.enabled=true",
                "app.notifications.push.project-id=10000000-0000-0000-0000-000000000001",
                "app.notifications.push.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(InstallationTokenCipher.class));
    }
}
