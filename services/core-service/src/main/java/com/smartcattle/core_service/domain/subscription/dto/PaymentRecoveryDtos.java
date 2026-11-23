package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PaymentRecoveryDtos {
    private PaymentRecoveryDtos() { }
    public enum Kind { RECONCILIATION, SETTLEMENT }
    public record Candidate(Kind kind, UUID farmId, UUID orderId, UUID eventId) { }
    public record Claim(Candidate candidate, UUID token, int attempt, Ticket ticket) { }
    public record RetryRequest(@Min(0) long expectedVersion, @NotBlank @Size(max = 500) String reason) { }
    public record Parked(Kind kind, UUID orderId, UUID farmId, UUID eventId, int attemptCount,
                         long totalAttemptCount, long version, String lastError, Instant updatedAt) { }
    public record EventException(UUID eventId,UUID orderId,UUID farmId,long amountVnd,String currency,
                                 String providerChannel,String providerReference,String reason,Instant receivedAt) { }
}
