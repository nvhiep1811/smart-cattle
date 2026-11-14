package com.smartcattle.core_service.domain.subscription.resolution;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PaymentEventResolutionDtos {
    private PaymentEventResolutionDtos() { }
    public enum Action { APPLY, APPROVE_REFUND, RECORD_REFUND }
    public record Command(@NotNull Action action, @NotNull @PositiveOrZero Long expectedVersion,
            boolean reconciledAndUndisputed, boolean transferVerified,
            @NotBlank @Size(max=120) String evidenceReference, @NotBlank @Size(max=500) String reason) { }
    public record Receipt(UUID id, UUID farmId, UUID orderId, UUID eventId, long version,
            String state, long amountVnd, Instant recordedAt) { }
    public record Case(UUID farmId, UUID orderId, UUID eventId, long amountVnd, String eventState,
            String settlementState, long version, String resolutionState, Instant receivedAt) { }
}
