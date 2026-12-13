package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class EmailPropertiesTest {
    @Test
    void idleQueueIsCheckedPromptlyWithoutAcceleratingFailureRetries() {
        var defaults = new EmailProperties(null, null, null, null, null, null).outbox();
        assertThat(defaults.pollDelay()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.retryBaseDelay()).isGreaterThanOrEqualTo(Duration.ofSeconds(30));
        var configured = new EmailProperties.Outbox(false, null, Duration.ofSeconds(45), 0, null, null, 0);
        assertThat(configured.pollDelay()).isEqualTo(Duration.ofSeconds(45));
    }

    @Test
    void absentOptionalSettingsUseSafeDevelopmentDefaults() {
        EmailProperties properties = new EmailProperties(null, null, null, null, null, null);

        assertThat(properties.provider()).isEqualTo("smtp");
        assertThat(properties.defaultLocale()).isEqualTo("vi");
        assertThat(properties.outbox().deliveryEnabled()).isFalse();
    }
}
