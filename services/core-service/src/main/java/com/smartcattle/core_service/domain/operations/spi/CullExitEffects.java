package com.smartcattle.core_service.domain.operations.spi;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * An animal leaving the farm because the owner accepted the work that carried it out (culling): the exit record, the
 * animal no longer active, and its lot completed when it was the last. The caller holds the farm lock and transaction.
 */
public interface CullExitEffects {
    void exitByWork(UUID farm, UUID cattle, String exitType, LocalDateTime at, String reason, UUID confirmedBy);
}
