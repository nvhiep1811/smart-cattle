package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AppProperties;
import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;

@Component
@Profile("prod")
public class ProductionTransportValidator implements InitializingBean {

    private final AppProperties appProperties;
    private final WebAuthnProperties webAuthnProperties;
    private final boolean startTlsRequired;

    public ProductionTransportValidator(
            AppProperties appProperties,
            WebAuthnProperties webAuthnProperties,
            @Value("${spring.mail.properties[mail.smtp.starttls.required]:false}") boolean startTlsRequired) {
        this.appProperties = appProperties;
        this.webAuthnProperties = webAuthnProperties;
        this.startTlsRequired = startTlsRequired;
    }

    @Override
    public void afterPropertiesSet() {
        requireHttps("app.password-reset.url", appProperties == null || appProperties.passwordReset() == null
                ? null : appProperties.passwordReset().url());
        requireHttps("webauthn.rp.origin", webAuthnProperties == null || webAuthnProperties.rp() == null
                ? null : webAuthnProperties.rp().origin());
        if (!startTlsRequired) {
            throw new IllegalStateException("spring.mail.properties[mail.smtp.starttls.required] must be true in production");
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
