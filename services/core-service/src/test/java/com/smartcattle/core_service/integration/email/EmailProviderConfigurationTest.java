package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class EmailProviderConfigurationTest {
    private final EmailProviderConfiguration configuration = new EmailProviderConfiguration();
    private final SmtpEmailSender smtp = mock(SmtpEmailSender.class);

    @Test
    void boundTimeZoneControlsRenderingIncludingDstWithoutDependingOnLanguage() {
        EmailProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
                "app.email.default-time-zone", "America/New_York", "app.email.default-locale", "en")))
                .bind("app.email", Bindable.of(EmailProperties.class)).get();
        EmailTemplateRenderer renderer = configuration.emailTemplateRenderer(properties);
        EmailMessage summer = renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET,
                "owner@example.test", Locale.ENGLISH, Map.of(), Map.of("token", "abc"), Instant.parse("2026-07-08T10:00:00Z")));
        EmailMessage winter = renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET,
                "owner@example.test", Locale.forLanguageTag("vi"), Map.of(), Map.of("token", "abc"), Instant.parse("2026-12-08T10:00:00Z")));
        assertThat(summer.body()).contains("08 Jul 2026, 06:00:00 (UTC-04:00)");
        assertThat(winter.body()).contains("08/12/2026, 05:00:00 (UTC-05:00)");
    }

    @Test
    void invalidTimeZoneFailsStartupRatherThanSilentlyUsingVietnam() {
        assertThatThrownBy(() -> new Binder(new MapConfigurationPropertySource(Map.of(
                "app.email.provider", "smtp", "app.email.default-time-zone", "Not/AZone")))
                .bind("app.email", Bindable.of(EmailProperties.class)).get())
                .isInstanceOf(RuntimeException.class);
    }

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
