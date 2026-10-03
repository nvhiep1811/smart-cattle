package com.smartcattle.core_service.domain.catalog.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.BarnSlots;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotCattle;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotAssignment;
import com.smartcattle.core_service.domain.catalog.dto.BarnSlotDtos.SlotRequest;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayoutType;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.repository.BarnSlotRepository;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where each animal stands in a tie-stall or pen barn. Writers run inside a command that already holds the farm
 * lock; the unique index on (farm, barn, slot) backs these checks.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BarnSlotService {
    private final CattleCommandGuard guard;
    private final BarnSlotRepository repo;
    private final CatalogRepository barns;
    private final CattleRepository cattle;
    private final OperationsClock clock;

    public static boolean slotted(BarnLayout layout) {
        return layout != null && layout.layoutType() != BarnLayoutType.GROUP;
    }

    /** The slot an animal entering the barn takes: the requested one, else the lowest free; none in group housing. */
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

    /** Owners move an animal to another free slot of its barn. */
    @Transactional
    public SlotAssignment change(UUID farm, UUID id, String key, SlotRequest r) {
        return guard.execute(farm, true, "PUT", "/cattle/" + id + "/slot", key, r, SlotAssignment.class, () -> {
            var at = repo.location(farm, id);
            if (!at.active()) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");
            if (at.barnId() == null) throw new AppException(ErrorCode.INVALID_INPUT, "Cattle is not in a barn");
            var barn = barns.barn(farm, at.barnId());
            if (!slotted(barn.layout())) throw new AppException(ErrorCode.INVALID_INPUT, "Group housing has no slots");
            inRange(barn, r.slotNo());
            var holder = repo.holder(farm, barn.id(), r.slotNo());
            if (holder.isPresent() && !holder.get().equals(id)) throw new AppException(ErrorCode.CONFLICT, "Slot is taken");
            UUID user = guard.authorize(farm, true);
            repo.assign(farm, id, r.slotNo());
            cattle.audit(farm, id, user, "SLOT_CHANGE");
            return new SlotAssignment(id, barn.id(), r.slotNo());
        });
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

    /** Owners and field workers read where every animal of the barn stands, with its health index. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BarnSlots slots(UUID farm, UUID id) {
        guard.authorize(farm, false);
        var b = barns.barn(farm, id);
        LocalDate today = clock.now().toLocalDate();
        var end = today.plusDays(1).atStartOfDay();
        var temperatures = repo.temperatures(farm, id, today.minusDays(HealthIndexRules.TEMPERATURE_DAYS - 1L).atStartOfDay());
        var gains = repo.dailyGains(farm, id, today.minusDays(HealthIndexRules.GAIN_DAYS - 1L).atStartOfDay(), end);
        var cases = repo.cases(farm, id, today.minusDays(HealthIndexRules.CASE_DAYS - 1L).atStartOfDay(), end);
        var vaccinations = repo.vaccinations(farm, id, today);
        var scans = repo.skinScans(farm, id,
                today.minusDays(HealthIndexRules.SKIN_SCAN_DAYS - 1L).atStartOfDay(clock.clock().getZone()).toInstant());
        var herd = repo.cattle(farm, id).stream().map(c -> new SlotCattle(c.id(), c.code(), c.breed(), c.sex(), c.slotNo(),
                c.latestWeightKg(), c.lastWeighedAt(), c.latestHealth(), HealthIndexRules.index(temperatures.get(c.id()),
                        gains.get(c.id()), cases.getOrDefault(c.id(), new Cases(null, null, null)), vaccinations.get(c.id()),
                        scans.get(c.id())))).toList();
        return new BarnSlots(b.id(), b.name(), b.status(), b.capacity(), b.occupancy(), b.layout(), herd);
    }

    private static void inRange(BarnResponse barn, int slot) {
        if (slot < 1 || slot > barn.capacity()) throw new AppException(ErrorCode.INVALID_INPUT, "Slot is outside the barn");
    }
}
