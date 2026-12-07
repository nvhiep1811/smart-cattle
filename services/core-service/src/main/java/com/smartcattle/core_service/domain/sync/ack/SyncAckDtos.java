package com.smartcattle.core_service.domain.sync.ack;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SyncAckDtos {
    private SyncAckDtos() { }

    public record Request(
            @NotNull UUID deviceId,
            @NotBlank @Size(max = 128) String cursor,
            SyncEventKind trigger,
            @Min(0) @Max(500) Integer itemsSent) {
        public Request(UUID deviceId, String cursor) {
            this(deviceId, cursor, null, null);
        }
    }

    public record Response(long acknowledgedSequence, Instant lastSyncAt) { }
}
