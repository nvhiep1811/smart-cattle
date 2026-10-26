package com.smartcattle.core_service.domain.catalog.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.BarnSlotAllocation;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayoutType;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.repository.BarnSlotRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where each animal stands in a tie-stall or pen barn. Writers run inside a command that already holds the farm
 * lock; the unique index on (farm, barn, slot) backs these checks.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BarnSlotService implements BarnSlotAllocation {
    private final BarnSlotRepository repo;

    public static boolean slotted(BarnLayout layout) {
        return layout != null && layout.layoutType() != BarnLayoutType.GROUP;
    }

    @Override
    public Integer entering(UUID farm, BarnResponse barn, Integer requested) {
        if (!slotted(barn.layout())) {
            if (requested != null) throw new AppException(ErrorCode.INVALID_INPUT, "Group housing has no slots");
            return null;
        }
        if (requested == null) {
            return repo.lowestFree(farm, barn.id(), barn.capacity())
                    .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Barn is full"));
        }
        inRange(barn, requested);
        if (repo.holder(farm, barn.id(), requested).isPresent()) throw new AppException(ErrorCode.CONFLICT, "Slot is taken");
        return requested;
    }

    @Override
    public void claim(UUID farm, BarnResponse barn, int slot, UUID cattle) {
        if (!slotted(barn.layout())) throw new AppException(ErrorCode.INVALID_INPUT, "Group housing has no slots");
        inRange(barn, slot);
        var holder = repo.holder(farm, barn.id(), slot);
        if (holder.isPresent() && !holder.get().equals(cattle)) throw new AppException(ErrorCode.CONFLICT, "Slot is taken");
    }

    /** Before a layout change: a slotted layout must still hold every occupied slot. */
    public void checkLayout(UUID farm, UUID barn, BarnLayout next, int capacity) {
        if (slotted(next) && repo.highestTaken(farm, barn) > capacity)
            throw new AppException(ErrorCode.CONFLICT, "Occupied slots fall outside the new layout");
    }

    /** After a layout change: group housing frees every slot; slotted barns seat cattle that have none. */
    public void settle(UUID farm, BarnResponse barn) {
        if (slotted(barn.layout())) repo.seat(farm, barn.id(), barn.capacity());
        else repo.clear(farm, barn.id());
    }

    private static void inRange(BarnResponse barn, int slot) {
        if (slot < 1 || slot > barn.capacity()) throw new AppException(ErrorCode.INVALID_INPUT, "Slot is outside the barn");
    }
}
