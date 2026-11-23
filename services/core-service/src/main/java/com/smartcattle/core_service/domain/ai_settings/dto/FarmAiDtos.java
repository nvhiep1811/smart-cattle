package com.smartcattle.core_service.domain.ai_settings.dto;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class FarmAiDtos {
    private FarmAiDtos() { }
    public enum Mode { PLATFORM, BYOK, HYBRID }
    public enum KeyStatus { CONFIGURED, REVOKED }
    public record PolicyChange(Mode mode, long expectedRevision, boolean platformFallbackConsent) { }
    public record KeyChange(String key, long expectedRevision) {
        @Override public String toString() { return "KeyChange[redacted]"; }
    }
    public record Policy(UUID farmId, Mode mode, long revision, boolean platformFallbackConsent) { }
    public record CredentialMetadata(Provider provider, long revision, KeyStatus status, Instant updatedAt) { }
    public record Settings(Mode mode, long revision, boolean platformFallbackConsent, List<Provider> supportedProviders,
                           List<CredentialMetadata> credentials) {
        public Settings { supportedProviders = List.copyOf(supportedProviders); credentials = List.copyOf(credentials); }
    }
    public record RewrapSummary(int examined, int rewrapped, int skipped) { }
}
