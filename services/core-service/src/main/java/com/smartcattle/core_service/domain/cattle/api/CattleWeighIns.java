package com.smartcattle.core_service.domain.cattle.api;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A weigh-in taken during a task, cow by cow: it goes into the animal's growth record like one typed on its page. The
 * caller has authorized the actor and holds the farm lock and transaction.
 */
public interface CattleWeighIns {
    /** INVALID_INPUT when the animal is not active in the farm or the time precedes its intake. */
    void weighIn(UUID farm, UUID cattle, UUID actor, LocalDateTime at, BigDecimal kg, String note);
}
