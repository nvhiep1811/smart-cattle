package com.smartcattle.core_service.domain.operations.acceptance;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Đợt 1c (5.8): Owner self-recorded readings for any active cow (weight, temperature, condition — strictly no photos).
 * Effective immediately with no review step; history records "Chủ trại ghi · không ảnh · HH:mm".
 */
public final class OwnerReadingDtos {
    private OwnerReadingDtos() { }

    public record OwnerReadingRequest(
            @DecimalMin("30") @DecimalMax("1500") @Digits(integer = 4, fraction = 2) BigDecimal weightKg,
            @DecimalMin("30") @DecimalMax("45") @Digits(integer = 2, fraction = 1) BigDecimal temperature,
            Boolean healthy,
            @Size(max = 12) List<@NotBlank String> signs,
            @Size(max = 5) List<@NotBlank @Size(max = 60) String> otherSigns,
            UUID isolationBarnId,
            @Size(max = 500) String note) { }

    public record OwnerReadingResult(
            UUID cattleId,
            UUID healthRecordId,
            UUID isolationBarnId,
            boolean caseOpened,
            LocalDateTime recordedAt) { }
}
