package com.smartcattle.core_service.domain.catalog.api;

import java.util.UUID;

/** The caller holds the farm lock and has validated the move in the same transaction. */
public interface LotBarnMovements {
    void claimVacantBarn(UUID farm, UUID lot, UUID barn, UUID actor);

    void releaseAfterDeparture(UUID farm, UUID lot, UUID barn, UUID actor);
}
