package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "webauthn")
public record WebAuthnProperties(
        Rp rp
) {
    public record Rp(String id, String name, String origin) {}
}
