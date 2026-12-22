package com.smartcattle.core_service.domain.operations.health;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

public final class LateHealthReports {
    private LateHealthReports() {}

    public record Submission(@Valid @NotNull HealthDtos.HealthRequest observation,
                             @DecimalMin(value="0", inclusive=false) @DecimalMax("2000") BigDecimal weightKg,
                             @Min(0) @Max(10) Integer photoCount) {}

    public record Review(@NotBlank @Size(max=1000) String note) {}
    public record Receipt(UUID id) {}
    public record Item(UUID id, UUID saleId, String cattleCode, LocalDateTime soldAt,
                       UUID reporterId, String reporterName, Instant receivedAt, Submission report,
                       Instant reviewedAt, UUID reviewerId, String reviewNote) {}
}
