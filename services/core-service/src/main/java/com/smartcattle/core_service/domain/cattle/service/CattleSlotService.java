package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.BarnSlotAllocation;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.cattle.dto.CattleSlotDtos.SlotAssignment;
import com.smartcattle.core_service.domain.cattle.dto.CattleSlotDtos.SlotRequest;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.repository.CattleSlotRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owners move an animal to another free slot of its barn. */
@Service
@RequiredArgsConstructor
public class CattleSlotService {
    private final FarmCommandGuard guard;
    private final CattleSlotRepository repo;
    private final CattleRepository cattle;
    private final CatalogLookup barns;
    private final BarnSlotAllocation slots;

    @Transactional
    public SlotAssignment change(UUID farm, UUID id, String key, SlotRequest r) {
        return guard.execute(farm, true, "PUT", "/cattle/" + id + "/slot", key, r, SlotAssignment.class, () -> {
            var at = repo.location(farm, id);
            if (!at.active()) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");
            if (at.barnId() == null) throw new AppException(ErrorCode.INVALID_INPUT, "Cattle is not in a barn");
            var barn = barns.requireBarn(farm, at.barnId());
            slots.claim(farm, barn, r.slotNo(), id);
            UUID user = guard.authorize(farm, true);
            repo.assign(farm, id, r.slotNo());
            cattle.audit(farm, id, user, "SLOT_CHANGE");
            return new SlotAssignment(id, barn.id(), r.slotNo());
        });
    }
}
