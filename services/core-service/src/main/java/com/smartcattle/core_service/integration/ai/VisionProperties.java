package com.smartcattle.core_service.integration.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

@ConfigurationProperties("app.ai")
public record VisionProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("http://ai-service:8000") URI baseUrl,
    @DefaultValue("") String serviceToken,
    @DefaultValue("1s") Duration connectTimeout,
    @DefaultValue("4s") Duration requestTimeout,
    @DefaultValue("2") int maxConcurrentCalls,
    @DefaultValue("65536") int maxResponseBytes
) {
    public VisionProperties {
        if (baseUrl == null || !Set.of("http", "https").contains(baseUrl.getScheme())
            || baseUrl.getHost() == null || baseUrl.getRawUserInfo() != null
            || baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null
            || !(baseUrl.getRawPath().isEmpty() || baseUrl.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("AI base URL must be an HTTP(S) origin");
        }
        if (serviceToken == null) serviceToken = "";
        if ((enabled && serviceToken.isEmpty())
            || serviceToken.chars().anyMatch(c -> c < 33 || c > 126)) {
            throw new IllegalArgumentException("AI service token is missing or invalid");
        }
        if (connectTimeout == null || requestTimeout == null || connectTimeout.isZero()
            || connectTimeout.isNegative() || requestTimeout.isZero() || requestTimeout.isNegative()
            || connectTimeout.compareTo(requestTimeout) > 0) {
            throw new IllegalArgumentException("AI timeouts must be positive and connect must not exceed request");
        }
        if (maxConcurrentCalls < 1 || maxConcurrentCalls > 16
            || maxResponseBytes < 1 || maxResponseBytes > 1048576) {
            throw new IllegalArgumentException("AI resource limits are outside the supported range");
        }
    }

    @Override public String toString() {
        return "VisionProperties[enabled=" + enabled + ", serviceToken=<redacted>]";
    }
}
