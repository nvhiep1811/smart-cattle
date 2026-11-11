package com.smartcattle.core_service.domain.notifications.installation;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class NotificationInstallationDtos {
    private NotificationInstallationDtos() { }
    public enum Platform { ANDROID, IOS }
    public enum State { ACTIVE, REVOKED, DISABLED }
    public record Register(@NotNull UUID projectId, @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{0,31}") String environment,
            @NotNull Platform platform, @NotNull @Pattern(regexp = "vi|en") String locale,
            @NotNull @Size(min = 1, max = 220) String pushToken,
            @NotNull @Min(0) Long expectedGeneration,
            @Pattern(regexp = "[A-Za-z0-9_-]{43}") String installationSecret) {
        @Override public String toString() { return "Register[redacted]"; }
    }
    public record Revoke(@NotNull @Min(1) Long expectedGeneration,
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String installationSecret) {
        @Override public String toString() { return "Revoke[redacted]"; }
    }
    public record Rotate(@NotNull @Min(1) Long expectedGeneration) { }
    public record Installation(UUID id, long generation, UUID projectId, String environment, Platform platform,
            String locale, State state, Instant updatedAt) { }
    /** Secret is returned only by a successful creation/rotation; never retained in a replay receipt. */
    public record Registered(UUID id, long generation, String installationSecret) {
        @Override public String toString() { return "Registered[redacted]"; }
    }
}
