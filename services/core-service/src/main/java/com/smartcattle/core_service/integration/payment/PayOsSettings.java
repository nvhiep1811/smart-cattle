package com.smartcattle.core_service.integration.payment;

import java.net.URI;
import java.time.Duration;

public record PayOsSettings(boolean enabled, URI baseUrl, String clientId, String apiKey,
                            String checksumKey, Duration timeout) {
    @Override public String toString() { return "PayOsSettings[enabled=" + enabled + ", credentials=REDACTED]"; }
}
