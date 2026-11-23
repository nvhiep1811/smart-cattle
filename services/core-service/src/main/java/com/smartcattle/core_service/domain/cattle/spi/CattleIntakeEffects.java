package com.smartcattle.core_service.domain.cattle.spi;

import java.time.LocalDate;
import java.util.UUID;

/** Ordered intake/history effects inside the cattle command's existing transaction and farm lock. */
public interface CattleIntakeEffects {
    void intake(UUID farm, UUID cattle, UUID actor, UUID batch, LocalDate entry);
    void reassign(UUID farm, UUID cattle, UUID batch);
    void voidMistakenIntake(UUID farm, UUID cattle, UUID actor);
}
