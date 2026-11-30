package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.auth.cookie")
public record AuthCookieProperties(
        boolean secure,
        String accessName,
        String refreshName
) {
    public AuthCookieProperties {
        if (accessName == null || accessName.isBlank()) {
            accessName = secure ? "__Secure-sc_at" : "sc_at";
        }
        if (refreshName == null || refreshName.isBlank()) {
            refreshName = secure ? "__Secure-sc_rt" : "sc_rt";
        }
    }
}
