package com.smartcattle.core_service.domain.operations.fcr;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

/** Closing an FCR period: the snapshot kept, and what changed in its period after it was closed. */
public final class FcrCloseDtos {
    private FcrCloseDtos() { }

    public record CloseRequest(@NotNull LocalDateTime from, @NotNull LocalDateTime to, @Size(max = 300) String note) { }

    public record Close(UUID id, LocalDateTime from, LocalDateTime to, BigDecimal fcr, BigDecimal totalFeedKg,
                        BigDecimal totalGainKg, BigDecimal feedCost, String note, Instant closedAt, String closedByName) { }

    /** ADDED: booked after the close; REPRICED: a replacement booked after it; VOIDED: cancelled after it. */
    public enum ChangeKind { ADDED, REPRICED, VOIDED }

    public record LateChange(ChangeKind kind, UUID feedLogId, LocalDateTime fedAt, BigDecimal quantityKg,
                             BigDecimal costAmount, Instant at, String byName, String reason) { }
}
