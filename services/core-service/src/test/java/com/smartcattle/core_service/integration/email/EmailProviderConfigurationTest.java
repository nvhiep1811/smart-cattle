package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class EmailProviderConfigurationTest {
    private final EmailProviderConfiguration configuration = new EmailProviderConfiguration();
    private final SmtpEmailSender smtp = mock(SmtpEmailSender.class);

    @Test
    void smtpSelectionUsesTheConfiguredAdapter() {
        EmailProperties properties = new EmailProperties("smtp", null, null, null, null, null);
        assertThat(configuration.emailSender(properties, smtp)).isSameAs(smtp);
    }

    @Test
    void unknownProviderFailsClosedAtStartup() {
        EmailProperties properties = new EmailProperties("unknown", null, null, null, null, null);
        assertThatThrownBy(() -> configuration.emailSender(properties, smtp))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider");
    }
}
