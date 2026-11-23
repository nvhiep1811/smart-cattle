package com.smartcattle.core_service.domain.sync.ack;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SyncAckDtos {
    private SyncAckDtos() { }

    public record Request(@NotNull UUID deviceId, @NotBlank @Size(max = 128) String cursor) { }
    public record Response(long acknowledgedSequence, Instant lastSyncAt) { }
}
