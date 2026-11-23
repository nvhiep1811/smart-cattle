package com.smartcattle.core_service.domain.catalog.spi;

import java.util.UUID;

/** A running lot placed in a barn takes the animals standing there; runs inside the catalog writer's farm lock. */
public interface LotPlacementEffects {
    void placed(UUID farm, UUID actor, UUID lot, UUID barn);
}
