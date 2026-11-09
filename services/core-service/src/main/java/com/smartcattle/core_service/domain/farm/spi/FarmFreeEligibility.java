package com.smartcattle.core_service.domain.farm.spi;

import java.util.UUID;

/** Caller authenticates the account; claim joins the caller's farm-creation transaction. */
public interface FarmFreeEligibility {
    boolean activePolicy();
    /** Locks the cutover barrier through the surrounding creation transaction. */
    boolean lockCreationPolicy();
    FreeEligibility inspect(UUID ownerId);
    void claim(UUID ownerId, UUID farmId);
}
