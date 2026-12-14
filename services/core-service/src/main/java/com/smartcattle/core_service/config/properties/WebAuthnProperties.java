package com.smartcattle.core_service.config.properties;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "webauthn")
public record WebAuthnProperties(
        Rp rp
) {
    /**
     * {@code origin} may list several comma-separated web origins (the owner portal {@code app.} and the
     * Super Admin console {@code admin.}) under one RP ID; a single origin keeps working unchanged.
     */
    public record Rp(String id, String name, String origin) {
        public Set<String> origins() {
            return parseOrigins(origin);
        }
    }

    public static Set<String> parseOrigins(String value) {
        Set<String> origins = new LinkedHashSet<>();
        if (value == null) return origins;
        Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .forEach(origins::add);
        return origins;
    }
}
