package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AiAddonDtos {
    private AiAddonDtos() {}

    public record AiAddonSkuDto(
            UUID id,
            String code,
            String name,
            AiMeter meter,
            long credits,
            long priceVnd,
            String currency,
            int validityDays,
            String status,
            long revision) {}

    public record CreateAiAddonSkuRequest(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 120) String name,
            @NotNull AiMeter meter,
            @Min(1) long credits,
            @Min(1) @Max(999_999_999_999L) long priceVnd,
            @Min(1) @Max(3650) int validityDays,
            @NotBlank String status) {}

    public record UpdateAiAddonSkuRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull AiMeter meter,
            @Min(1) long credits,
            @Min(1) @Max(999_999_999_999L) long priceVnd,
            @Min(1) @Max(3650) int validityDays,
            @NotBlank String status,
            @NotNull @Min(1) Long expectedRevision) {}

    public record PrepareAiAddonOrderRequest(
            @NotNull UUID skuId,
            @NotNull @Min(1) Long expectedRevision,
            @NotBlank @Size(max = 120) String idempotencyKey) {}

    public record AiAddonOrderDto(
            UUID id,
            UUID farmId,
            UUID ownerUserId,
            UUID skuId,
            String skuCode,
            long skuRevision,
            AiMeter meter,
            long credits,
            long amountVnd,
            String currency,
            int validityDays,
            String status,
            Instant createdAt,
            Instant expiresAt,
            Instant settledAt) {}

    public record AiAddonLotDto(
            UUID id,
            UUID sourceOrderId,
            AiMeter meter,
            long initialCredits,
            long remainingCredits,
            long reservedCredits,
            long availableCredits,
            Instant grantedAt,
            Instant expiresAt) {}

    public record AiAddonLotsOverviewDto(
            boolean enabled,
            long totalAvailableVisionCredits,
            List<AiAddonLotDto> lots) {}
}
