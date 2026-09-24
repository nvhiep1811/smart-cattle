package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Cors cors,
        PasswordReset passwordReset
) {
    public record Cors(String allowedOrigins) {}
    public record PasswordReset(String from, String url) {}
}
