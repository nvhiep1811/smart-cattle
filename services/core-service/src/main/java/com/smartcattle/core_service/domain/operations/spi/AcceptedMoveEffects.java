package com.smartcattle.core_service.domain.operations.spi;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * After the owner accepts a move (its cows already moved), the work's origin closes what it opened: a field request is
 * closed with the time the work was handed in. Nothing when the task came from elsewhere. The caller holds the transaction.
 */
public interface AcceptedMoveEffects {
    void moveAccepted(UUID farm, UUID task, LocalDateTime at, UUID owner);
}
