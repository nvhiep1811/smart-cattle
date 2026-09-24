package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.util.Set;

/** Configuration for the private Cloudflare R2 S3-compatible bucket. */
@ConfigurationProperties("app.r2")
public record R2Properties(
        @DefaultValue("") String endpoint,
        @DefaultValue("") String accessKey,
        @DefaultValue("") String secretKey,
        @DefaultValue("") String bucket) {
    public R2Properties {
        endpoint = normalize(endpoint);
        accessKey = normalize(accessKey);
        secretKey = normalize(secretKey);
        bucket = normalize(bucket);

        boolean configured = !endpoint.isEmpty() && !accessKey.isEmpty()
                && !secretKey.isEmpty() && !bucket.isEmpty();
        boolean anyValue = !endpoint.isEmpty() || !accessKey.isEmpty() || !secretKey.isEmpty() || !bucket.isEmpty();
        if (anyValue && !configured) {
            throw new IllegalArgumentException("R2 configuration must include endpoint, credentials, and bucket");
        }
        if (configured)
            validateEndpoint(parseEndpoint(endpoint));
    }

    public boolean configured() {
        return !endpoint.isEmpty() && !accessKey.isEmpty() && !secretKey.isEmpty() && !bucket.isEmpty();
    }

    public URI endpointUri() {
        return parseEndpoint(endpoint);
    }

    private static URI parseEndpoint(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("R2 endpoint is not a valid URI", ex);
        }
    }

    @Override
    public String toString() {
        return "R2Properties[endpoint=" + endpoint + ", bucket=" + bucket
                + ", accessKey=<redacted>, secretKey=<redacted>]";
    }

    private static void validateEndpoint(URI value) {
        if (!Set.of("https").contains(value.getScheme()) || value.getHost() == null
                || value.getRawUserInfo() != null || value.getRawQuery() != null
                || value.getRawFragment() != null
                || !(value.getRawPath().isEmpty() || value.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("R2 endpoint must be an HTTPS origin");
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
