package com.smartcattle.core_service.domain.catalog.api;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import java.util.UUID;

/** Slot rules of tie-stall and pen barns for cattle commands that already hold the farm lock. */
public interface BarnSlotAllocation {
    /** The slot an animal entering the barn takes: the requested one, else the lowest free; none in group housing. */
    Integer entering(UUID farm, BarnResponse barn, Integer requested);

    /** Checks that the animal may take the slot of its own barn: slotted layout, in range, free or already its own. */
    void claim(UUID farm, BarnResponse barn, int slot, UUID cattle);
}
