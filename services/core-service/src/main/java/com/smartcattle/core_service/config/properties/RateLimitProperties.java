package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration for resolving the client address behind an explicitly trusted ingress. */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(String trustedProxyCidrs) {
    public RateLimitProperties {
        trustedProxyCidrs = trustedProxyCidrs == null ? "" : trustedProxyCidrs;
    }
}
