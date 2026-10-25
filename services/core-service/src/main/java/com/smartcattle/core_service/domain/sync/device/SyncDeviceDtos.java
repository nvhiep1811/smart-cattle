package com.smartcattle.core_service.domain.sync.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SyncDeviceDtos {
    private SyncDeviceDtos() { }
    public enum Platform { ANDROID, IOS }
    public record RegisterRequest(@NotNull UUID installationId, @NotNull Platform platform,
            @NotBlank @Size(max = 64) String appVersion) { }
    public record Device(UUID id, UUID installationId, Platform platform, String appVersion,
            String status, Instant lastSyncAt, Instant createdAt, Instant updatedAt) { }
}
