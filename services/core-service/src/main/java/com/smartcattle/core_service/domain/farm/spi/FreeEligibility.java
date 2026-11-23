package com.smartcattle.core_service.domain.farm.spi;

import java.util.UUID;

/** Account-level eligibility, not a grant and never proof of ownership of a physical farm. */
public record FreeEligibility(boolean eligible, UUID allocatedFarmId, boolean legacyOwner) { }
