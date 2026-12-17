package com.smartcattle.core_service.domain.cattle.api;

import java.util.Optional;
import java.util.UUID;

/** Empty for cattle outside the farm or otherwise not visible. */
public interface CattleStatusLookup {
    enum State { ACTIVE, INACTIVE }

    Optional<State> findStatus(UUID farmId, UUID cattleId);
}
