package com.smartcattle.core_service.domain.cattle.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Slots of tie-stall and pen barns are numbered row by row from 1; group housing has none. */
public final class CattleSlotDtos {
    private CattleSlotDtos() { }

    /** PUT /cattle/{id}/slot: move an animal to another free slot of its own barn. */
    public record SlotRequest(@NotNull @Min(1) Integer slotNo) { }

    public record SlotAssignment(UUID cattleId, UUID barnId, Integer slotNo) { }
}
