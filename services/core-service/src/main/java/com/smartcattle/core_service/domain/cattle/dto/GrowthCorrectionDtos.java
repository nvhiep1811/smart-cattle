package com.smartcattle.core_service.domain.cattle.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class GrowthCorrectionDtos {
    private GrowthCorrectionDtos() { }

    public record CorrectRequest(@NotNull @PastOrPresent LocalDateTime measuredAt,
            @NotNull @DecimalMin(value="0", inclusive=false) @Digits(integer=9, fraction=3) BigDecimal weightKg,
            @Size(max=1000) String note,
            @NotNull @Min(0) @JsonDeserialize(using=VersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=1000) String reason) {
        public CorrectRequest {
            reason = reason == null ? null : reason.trim();
            // PostgreSQL TIMESTAMP precision is microseconds; normalize before no-op checks and receipt hashing.
            measuredAt = measuredAt == null ? null : measuredAt.truncatedTo(ChronoUnit.MICROS);
        }
        @JsonAnySetter public void rejectUnknownField(String name, Object ignored) {
            throw new IllegalArgumentException("Unsupported growth correction field: " + name);
        }
    }
    public static final class VersionDeserializer extends ValueDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT))
                throw new IllegalArgumentException("expectedVersion must be an integer");
            return parser.getLongValue();
        }
    }
    public record Values(LocalDateTime measuredAt, BigDecimal weightKg, String note) { }
    public record Detail(UUID id, UUID cattleId, LocalDateTime measuredAt, BigDecimal weightKg,
            BigDecimal adgKgPerDay, String note, Instant createdAt, UUID createdBy, Instant updatedAt, long version) { }
    public record Correction(UUID id, UUID growthRecordId, long previousVersion, long version, UUID actorId,
            String reason, Instant correctedAt, Values before, Values after) { }
}
