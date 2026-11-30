package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.config.ProductionTransportValidator;
import com.smartcattle.core_service.config.properties.AppProperties;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import java.util.Base64;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailOriginNormalizationTest {
    @ParameterizedTest
    @CsvSource({"https://app.example.test,https://app.example.test",
            "https://app.example.test/,https://app.example.test",
            "https://app.example.test:8443/,https://app.example.test:8443"})
    void startupAcceptedOriginsAreNormalizedForEmailLinkConsumers(String configured, String normalized) {
        EmailProperties properties = properties(configured);

        assertThatCode(() -> validator(properties).afterPropertiesSet()).doesNotThrowAnyException();
        assertThat(properties.publicWebOrigin()).isEqualTo(normalized);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://app.example.test/path", "https://app.example.test//",
            "https://app.example.test?redirect=evil", "https://app.example.test#fragment",
            "https://user@app.example.test", "https://app.example.test?", "https://app.example.test#",
            "https://app.example.test:bad", "http://app.example.test", "https:///", ""})
    void unsafeOriginsStillFailClosedAtProductionStartup(String origin) {
        assertThatThrownBy(() -> validator(properties(origin)).afterPropertiesSet())
                .isInstanceOf(RuntimeException.class);
    }

    private static EmailProperties properties(String origin) {
        return new EmailProperties("smtp", "sender@example.test", "support@example.test", origin, "vi",
                new EmailProperties.Outbox(true, Base64.getEncoder().encodeToString(new byte[32]),
                        null, 0, null, null, 0));
    }

    private static ProductionTransportValidator validator(EmailProperties properties) {
        return new ProductionTransportValidator(
                new AppProperties(new AppProperties.PasswordReset("https://app.example.test/reset-password")),
                new WebAuthnProperties(new WebAuthnProperties.Rp("app.example.test", "SmartCattle",
                        "https://app.example.test")),
                properties,
                new AuthCookieProperties(true, "__Secure-sc_at", "__Secure-sc_rt"),
                "smtp.example.test", "fixture-sender", "fixture-password", true, true);
    }
}
