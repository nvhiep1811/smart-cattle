package com.smartcattle.core_service.domain.subscription.upgrade;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class PaidUpgradeResolutionDtos {
    private PaidUpgradeResolutionDtos() { }
    public enum Choice { FARM_CREDIT, MANUAL_REFUND }
    public enum Outcome { CREDITED, REFUND_APPROVED, REFUND_RECORDED }
    public enum State { ELIGIBLE, REQUESTED, CREDITED, REFUND_APPROVED, REFUND_RECORDED }
    public record Choose(@NotNull Choice choice, @NotNull @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max = 500) String reason) { }
    /** An immutable request receipt, never evidence of credited funds or an executed refund. */
    public record ChoiceReceipt(UUID resolutionId, UUID farmId, UUID orderId, long version, Choice choice,
            long paidAmountVnd, Instant requestedAt) { }
    public record Confirm(@NotNull @Positive Long expectedVersion, @NotNull Choice choice,
            @AssertTrue boolean reconciledAndUndisputed, @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{3,120}") String evidenceReference,
            @NotBlank @Size(max = 500) String reason) { }
    /** Records a completed external operation. It never instructs the backend to send money. */
    public record RecordRefund(@NotNull @Positive Long expectedVersion, @AssertTrue boolean transferVerified,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{3,120}") String transferReference) { }
    public record OutcomeReceipt(UUID resolutionId, UUID farmId, UUID orderId, long version, Choice choice,
            Outcome outcome, long paidAmountVnd, Instant recordedAt) { }
    public record View(UUID resolutionId, UUID farmId, UUID orderId, long version, Choice choice,
            State state, long paidAmountVnd) { }
}
