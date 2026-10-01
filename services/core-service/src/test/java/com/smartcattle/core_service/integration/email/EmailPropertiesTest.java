package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailPropertiesTest {
    @Test
    void absentOptionalSettingsUseSafeDevelopmentDefaults() {
        EmailProperties properties = new EmailProperties(null, null, null, null, null, null);

        assertThat(properties.provider()).isEqualTo("smtp");
        assertThat(properties.defaultLocale()).isEqualTo("vi");
        assertThat(properties.outbox().deliveryEnabled()).isFalse();
    }
}
