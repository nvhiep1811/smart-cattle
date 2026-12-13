package com.smartcattle.core_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Reject missing or sample secrets before production starts; never include key material in errors. */
@Component
@Profile("prod")
final class ProductionJwtKey {
    ProductionJwtKey(@Value("${jwt.secret:}") String secret) {
        String key = secret.strip();
        String normalized = key.toLowerCase(Locale.ROOT).replace('_', '-');
        if (key.getBytes(StandardCharsets.UTF_8).length < 32
                || normalized.startsWith("replace-with-")
                || normalized.startsWith("change-this-")
                || key.codePoints().distinct().limit(2).count() < 2) {
            throw new IllegalStateException("Production requires a private, randomly generated JWT_SECRET of at least 32 bytes");
        }
    }
}
