package com.smartcattle.core_service.config.properties;

import com.smartcattle.core_service.integration.payment.PayOsSettings;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Disabled-by-default payOS transport configuration. Secrets are never exposed in toString(). */
@ConfigurationProperties("app.payos")
public record PayOsProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("https://api-merchant.payos.vn") URI baseUrl,
        @DefaultValue("") String clientId,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String checksumKey,
        @DefaultValue("2s") Duration timeout,
        @DefaultValue("payos-default") String channel,
        @DefaultValue("") String cancelUrl,
        @DefaultValue("") String returnUrl) {
    public PayOsProperties {
        clientId = normalize(clientId);
        apiKey = normalize(apiKey);
        checksumKey = normalize(checksumKey);
        channel = normalize(channel);
        if (baseUrl == null || !"https".equals(baseUrl.getScheme())
                || !"api-merchant.payos.vn".equals(baseUrl.getHost())
                || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null
                || baseUrl.getFragment() != null || !(baseUrl.getPath().isEmpty() || "/".equals(baseUrl.getPath()))) {
            throw new IllegalArgumentException("payOS base URL must be the official HTTPS origin");
        }
        if (timeout == null || timeout.compareTo(Duration.ofMillis(50)) < 0
                || timeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("payOS timeout must be between 50 milliseconds and 30 seconds");
        }
        if (!channel.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new IllegalArgumentException("payOS channel is invalid");
        }
        if (enabled && (!callbackUrl(cancelUrl) || !callbackUrl(returnUrl))) {
            throw new IllegalArgumentException("Enabled payOS configuration requires HTTPS callback URLs");
        }
        if (enabled && (clientId.isEmpty() || apiKey.isEmpty() || checksumKey.isEmpty())) {
            throw new IllegalArgumentException("Enabled payOS configuration requires credentials");
        }
    }

    public PayOsSettings transportSettings() {
        return new PayOsSettings(enabled, baseUrl, clientId, apiKey, checksumKey, timeout);
    }

    public URI cancelUri() { return URI.create(cancelUrl); }

    public URI returnUri() { return URI.create(returnUrl); }

    @Override public String toString() {
        return "PayOsProperties[enabled=" + enabled + ", baseUrl=" + baseUrl
                + ", channel=" + channel + ", credentials=<redacted>]";
    }

    private static boolean callbackUrl(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getFragment() == null && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
