package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AppProperties;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import com.smartcattle.core_service.integration.email.EmailProperties;
import java.util.Base64;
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
    void rejectsHttpAdminOriginInWebAuthnOriginList() {
        var validator = validator("https://app.example.test/reset-password",
                "https://app.example.test,http://admin.example.test");

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("webauthn.rp.origin");
    }

    @Test
    void acceptsHttpsOwnerAndAdminWebAuthnOrigins() {
        var validator = validator("https://app.example.test/reset-password",
                "https://app.example.test,https://admin.example.test");

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void rejectsHttpAdminPasswordResetUrlInProduction() {
        var validator = validator("https://app.example.test/reset-password", "https://app.example.test");
        validator.setAdminPasswordResetUrl("http://admin.example.test/reset-password");

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.password-reset.admin-url");
    }

    @Test
    void blankAdminPasswordResetUrlIsAllowed() {
        var validator = validator("https://app.example.test/reset-password", "https://app.example.test");
        validator.setAdminPasswordResetUrl("");

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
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
                appProperties, webAuthnProperties, validEmail(), validAuthCookies(),
                "smtp.example.test", "sender", "password",
                true, false).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mail.smtp.starttls.required");

        assertThatCode(() -> new ProductionTransportValidator(
                appProperties, webAuthnProperties, validEmail(), validAuthCookies(),
                "smtp.example.test", "sender", "password",
                true, true).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsInsecureOrUnprefixedAuthCookiesInProduction() {
        var insecure = new AuthCookieProperties(false, "sc_at", "sc_rt");
        assertThatThrownBy(() -> validator(insecure).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.auth.cookie.secure");

        var unprefixed = new AuthCookieProperties(true, "sc_at", "__Secure-sc_rt");
        assertThatThrownBy(() -> validator(unprefixed).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("__Secure-");

        var duplicate = new AuthCookieProperties(true, "__Secure-sc", "__Secure-sc");
        assertThatThrownBy(() -> validator(duplicate).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("distinct");
    }

    @Test void refusesEmailDeliveryWithoutRequiredProductionConfiguration() {
        var email = validEmail();
        var disabled = new EmailProperties("smtp", email.from(), email.supportTo(), email.publicWebOrigin(),
                "vi", new EmailProperties.Outbox(false, email.outbox().encryptionKey(), null, 0, null, null, 0));
        assertThatThrownBy(() -> validator(disabled).afterPropertiesSet())
                .hasMessageContaining("delivery-enabled");
        var unsafeOrigin = new EmailProperties("smtp", email.from(), email.supportTo(), "http://app.example.test",
                "vi", email.outbox());
        assertThatThrownBy(() -> validator(unsafeOrigin).afterPropertiesSet())
                .hasMessageContaining("app.email.public-web-origin");
        var missingKey = new EmailProperties("smtp", email.from(), email.supportTo(), email.publicWebOrigin(),
                "vi", new EmailProperties.Outbox(true, "", null, 0, null, null, 0));
        assertThatThrownBy(() -> validator(missingKey).afterPropertiesSet())
                .hasMessageContaining("app.email.outbox.encryption-key");
        var unknownProvider = new EmailProperties("other", email.from(), email.supportTo(), email.publicWebOrigin(),
                "vi", email.outbox());
        assertThatThrownBy(() -> validator(unknownProvider).afterPropertiesSet())
                .hasMessageContaining("app.email.provider");
    }

    private ProductionTransportValidator validator(String resetUrl, String origin) {
        return new ProductionTransportValidator(
                appProperties(resetUrl),
                webAuthnProperties(origin),
                validEmail(), validAuthCookies(),
                "smtp.example.test", "sender", "password", true, true);
    }

    private ProductionTransportValidator validator(EmailProperties properties) {
        return new ProductionTransportValidator(appProperties("https://app.example.test/reset-password"),
                webAuthnProperties("https://app.example.test"), properties, validAuthCookies(),
                "smtp.example.test", "sender", "password", true, true);
    }

    private ProductionTransportValidator validator(AuthCookieProperties cookies) {
        return new ProductionTransportValidator(appProperties("https://app.example.test/reset-password"),
                webAuthnProperties("https://app.example.test"), validEmail(), cookies,
                "smtp.example.test", "sender", "password", true, true);
    }

    private AuthCookieProperties validAuthCookies() {
        return new AuthCookieProperties(true, "__Secure-sc_at", "__Secure-sc_rt");
    }

    private EmailProperties validEmail() {
        return new EmailProperties("smtp", "noreply@example.test", "support@example.test",
                "https://app.example.test", "vi", new EmailProperties.Outbox(true,
                Base64.getEncoder().encodeToString(new byte[32]), null, 0, null, null, 0));
    }

    private AppProperties appProperties(String resetUrl) {
        return new AppProperties(new AppProperties.PasswordReset(resetUrl));
    }

    private WebAuthnProperties webAuthnProperties(String origin) {
        return new WebAuthnProperties(new WebAuthnProperties.Rp("app.example.test", "SmartCattle", origin));
    }
}
