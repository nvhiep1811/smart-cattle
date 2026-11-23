package com.smartcattle.core_service.domain.cattle.api;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Moving an animal because the owner accepted the work that walked it there. Into isolation it keeps its lot; into any
 * other barn it joins that barn's lot (one lot, one barn). Nothing when it is there already or no longer on the farm.
 * The caller has authorized the actor and holds the farm lock and transaction.
 */
public interface CattleRelocation {
    /** CONFLICT when the barn is full or inactive. */
    void relocate(UUID farm, UUID cattle, UUID barn, UUID actor, LocalDateTime at, String reason);
}
