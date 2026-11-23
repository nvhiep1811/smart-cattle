package com.smartcattle.core_service.domain.cattle.api;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Separating a sick animal at once (design: luồng làm việc, mục 10, Tách ngay): the reporter moves it into an isolation
 * barn without waiting for the owner. Only into an isolation barn with room, or an empty barn (no animal, no lot) on a
 * farm that has none; the animal keeps its lot. The caller has authorized the actor and holds the farm lock and
 * transaction.
 */
public interface CattleIsolation {
    /**
     * Moves the animal; INVALID_INPUT when the barn is neither for isolation nor empty, CONFLICT when it is full or
     * inactive.
     */
    void isolate(UUID farm, UUID cattle, UUID isolationBarn, UUID actor, LocalDateTime at, String reason);

    /**
     * Moves an animal out of isolation (recovered, or not sick) into a barn that is not for isolation, keeping its lot;
     * nothing when it is there already. INVALID_INPUT for an isolation barn, CONFLICT when it is full or inactive.
     */
    void release(UUID farm, UUID cattle, UUID barn, UUID actor, LocalDateTime at, String reason);
}
