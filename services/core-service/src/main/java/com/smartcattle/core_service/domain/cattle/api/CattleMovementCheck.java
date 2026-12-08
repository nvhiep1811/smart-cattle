package com.smartcattle.core_service.domain.cattle.api;

import java.util.List;
import java.util.UUID;

/** Check a move without reserving its destination. The caller holds the farm lock. */
public interface CattleMovementCheck {
    void validateMoveGroup(UUID farm, List<UUID> cattle, UUID barn);
}
