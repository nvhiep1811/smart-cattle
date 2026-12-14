package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AppProperties;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import com.smartcattle.core_service.integration.email.EmailProperties;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Base64;

@Component
@Profile("prod")
public class ProductionTransportValidator implements InitializingBean {

    private final AppProperties appProperties;
    private final WebAuthnProperties webAuthnProperties;
    private final EmailProperties emailProperties;
    private final AuthCookieProperties authCookieProperties;
    private final String mailHost;
    private final String mailUsername;
    private final String mailPassword;
    private final boolean startTlsEnabled;
    private final boolean startTlsRequired;
    /** Optional: where a Super Admin's reset link opens; when set it must be HTTPS like the owner link. */
    private String adminPasswordResetUrl = "";

    public ProductionTransportValidator(
            AppProperties appProperties,
            WebAuthnProperties webAuthnProperties,
            EmailProperties emailProperties,
            AuthCookieProperties authCookieProperties,
            @Value("${spring.mail.host:}") String mailHost,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${spring.mail.password:}") String mailPassword,
            @Value("${spring.mail.properties[mail.smtp.starttls.enable]:false}") boolean startTlsEnabled,
            @Value("${spring.mail.properties[mail.smtp.starttls.required]:false}") boolean startTlsRequired) {
        this.appProperties = appProperties;
        this.webAuthnProperties = webAuthnProperties;
        this.emailProperties = emailProperties;
        this.authCookieProperties = authCookieProperties;
        this.mailHost = mailHost;
        this.mailUsername = mailUsername;
        this.mailPassword = mailPassword;
        this.startTlsEnabled = startTlsEnabled;
        this.startTlsRequired = startTlsRequired;
    }

    @Value("${app.password-reset.admin-url:}")
    void setAdminPasswordResetUrl(String adminPasswordResetUrl) {
        this.adminPasswordResetUrl = adminPasswordResetUrl == null ? "" : adminPasswordResetUrl;
    }

    @Override
    public void afterPropertiesSet() {
        if (!adminPasswordResetUrl.isBlank()) requireHttps("app.password-reset.admin-url", adminPasswordResetUrl);
        requireHttps("app.password-reset.url", appProperties == null || appProperties.passwordReset() == null
                ? null : appProperties.passwordReset().url());
        var webAuthnOrigins = webAuthnProperties == null || webAuthnProperties.rp() == null
                ? java.util.Set.<String>of() : webAuthnProperties.rp().origins();
        if (webAuthnOrigins.isEmpty()) requireHttps("webauthn.rp.origin", null);
        webAuthnOrigins.forEach(origin -> requireHttps("webauthn.rp.origin", origin));
        if (emailProperties == null || !"smtp".equals(emailProperties.provider())) {
            throw new IllegalStateException("app.email.provider must select a supported provider in production");
        }
        if (emailProperties.outbox() == null || !emailProperties.outbox().deliveryEnabled()) {
            throw new IllegalStateException("app.email.outbox.delivery-enabled must be true in production");
        }
        requirePublicOrigin(emailProperties.publicWebOrigin());
        requireAddress("app.email.from", emailProperties.from());
        requireAddress("app.email.support-to", emailProperties.supportTo());
        requireEncryptionKey(emailProperties.outbox().encryptionKey());
        requireAuthCookies();
        if (mailHost == null || mailHost.isBlank() || mailUsername == null || mailUsername.isBlank()
                || mailPassword == null || mailPassword.isBlank()) {
            throw new IllegalStateException("spring.mail SMTP host, username and password are required in production");
        }
        if (!startTlsEnabled || !startTlsRequired) {
            throw new IllegalStateException("spring.mail.properties[mail.smtp.starttls.required] must be true in production");
        }
    }

    private void requireAuthCookies() {
        if (authCookieProperties == null || !authCookieProperties.secure()) {
            throw new IllegalStateException("app.auth.cookie.secure must be true in production");
        }
        String accessName = authCookieProperties.accessName();
        String refreshName = authCookieProperties.refreshName();
        if (accessName == null || !accessName.startsWith("__Secure-")
                || refreshName == null || !refreshName.startsWith("__Secure-")) {
            throw new IllegalStateException("app.auth.cookie names must use the __Secure- prefix in production");
        }
        if (accessName.equals(refreshName)) {
            throw new IllegalStateException("app.auth.cookie access-name and refresh-name must be distinct in production");
        }
    }

    private void requireAddress(String property, String address) {
        if (address == null || !address.matches("^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+$")) {
            throw new IllegalStateException(property + " must be a valid email address in production");
        }
    }

    private void requirePublicOrigin(String value) {
        requireHttps("app.email.public-web-origin", value);
        URI uri = URI.create(value);
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !"/".equals(uri.getRawPath()))) {
            throw new IllegalStateException("app.email.public-web-origin must be an HTTPS origin in production");
        }
    }

    private void requireEncryptionKey(String encoded) {
        try {
            if (encoded == null || Base64.getDecoder().decode(encoded).length != 32) {
                throw new IllegalStateException("app.email.outbox.encryption-key must be Base64 for 32 bytes");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("app.email.outbox.encryption-key must be Base64 for 32 bytes", invalid);
        }
    }

    private void requireHttps(String property, String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalStateException(property + " must be a non-empty HTTPS URL in production");
        }
        try {
            URI uri = URI.create(rawValue.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new IllegalStateException(property + " must be a non-empty HTTPS URL in production");
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(property + " must be a non-empty HTTPS URL in production", exception);
        }
    }
}
