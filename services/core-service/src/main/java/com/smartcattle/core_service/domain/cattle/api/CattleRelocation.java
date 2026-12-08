package com.smartcattle.core_service.domain.cattle.api;

import java.time.LocalDateTime;
import java.util.UUID;

/** A movement keeps the original lot. Callers of these commands hold the farm lock and transaction. */
public interface CattleRelocation {
    /** Move an active cow unless it is already there. */
    void relocate(UUID farm, UUID cattle, UUID barn, UUID actor, LocalDateTime at, String reason);
}
