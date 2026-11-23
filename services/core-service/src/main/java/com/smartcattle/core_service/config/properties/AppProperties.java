package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        PasswordReset passwordReset
) {
    public record PasswordReset(String url) {}
}
