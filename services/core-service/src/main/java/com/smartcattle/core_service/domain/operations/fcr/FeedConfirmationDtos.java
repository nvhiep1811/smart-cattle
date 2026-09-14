package com.smartcattle.core_service.domain.operations.fcr;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

public final class FeedConfirmationDtos {
    private FeedConfirmationDtos() {}
    public record Request(@NotNull LocalDateTime from,@NotNull LocalDateTime to,
                          @NotNull @AssertTrue Boolean confirmed) {}
    public record Confirmation(UUID id,UUID productionBatchId,LocalDateTime from,LocalDateTime to,
                               long sourceRevision,UUID confirmedBy,Instant confirmedAt,
                               boolean current,Instant invalidatedAt) {}
}
