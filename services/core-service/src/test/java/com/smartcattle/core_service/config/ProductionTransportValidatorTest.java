package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AppProperties;
import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionTransportValidatorTest {

    @Test
    void rejectsHttpPasswordResetUrlInProduction() {
        var validator = validator("http://app.example.test/reset-password", "https://app.example.test");

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.password-reset.url");
    }

    @Test
    void rejectsHttpWebAuthnOriginInProduction() {
        var validator = validator("https://app.example.test/reset-password", "http://app.example.test");

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("webauthn.rp.origin");
    }

    @Test
    void rejectsMissingProductionTransportValues() {
        var validator = validator("", "https://app.example.test");

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.password-reset.url");
    }

    @Test
    void requiresStartTlsAndHttpsForProduction() {
        var appProperties = appProperties("https://app.example.test/reset-password");
        var webAuthnProperties = webAuthnProperties("https://app.example.test");

        assertThatThrownBy(() -> new ProductionTransportValidator(
                appProperties, webAuthnProperties, false).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mail.smtp.starttls.required");

        assertThatCode(() -> new ProductionTransportValidator(
                appProperties, webAuthnProperties, true).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    private ProductionTransportValidator validator(String resetUrl, String origin) {
        return new ProductionTransportValidator(
                appProperties(resetUrl),
                webAuthnProperties(origin),
                true);
    }

    private AppProperties appProperties(String resetUrl) {
        return new AppProperties(null, new AppProperties.PasswordReset("noreply@example.test", resetUrl));
    }

    private WebAuthnProperties webAuthnProperties(String origin) {
        return new WebAuthnProperties(new WebAuthnProperties.Rp("app.example.test", "SmartCattle", origin));
    }
}
