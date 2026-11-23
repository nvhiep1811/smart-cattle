package com.smartcattle.core_service.domain.sales.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.UUID;

public final class CattleExitDtos {
    private CattleExitDtos() {}

    public record Request(@NotNull UUID cattleId, @NotBlank @Size(max=40) String exitType,
            @NotNull LocalDateTime exitedAt, @NotBlank @Size(max=2000) String reason,
            @Size(max=2000) String note) {
        @JsonAnySetter
        public void rejectUnknown(String field,Object value) {
            throw new IllegalArgumentException("Unknown cattle exit field: "+field);
        }
    }

    public record Exit(UUID id, UUID farmId, UUID cattleId, String exitType,
            LocalDateTime exitedAt, String reason, String note, UUID confirmedBy, Instant createdAt) {}
}
