package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.BarnSlots;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.SlotCattle;
import com.smartcattle.core_service.domain.reporting.repository.BarnSlotReadRepository;
import com.smartcattle.core_service.domain.reporting.repository.CowWatchRepository;
import com.smartcattle.core_service.domain.reporting.repository.CowWatchRepository.Watch;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read side of tie-stall and pen barns: where every animal stands, with its health index. */
@Service
@RequiredArgsConstructor
public class BarnSlotReadService {
    private final FarmCommandGuard guard;
    private final BarnSlotReadRepository repo;
    private final CowWatchRepository watches;
    private final CatalogLookup barns;
    private final OperationsClock clock;

    /** Owners and field workers read where every animal of the barn stands, with its health index. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BarnSlots slots(UUID farm, UUID id) {
        guard.authorize(farm, false);
        var b = barns.requireBarn(farm, id);
        LocalDate today = clock.now().toLocalDate();
        var end = today.plusDays(1).atStartOfDay();
        var temperatures = repo.temperatures(farm, id, today.minusDays(HealthIndexRules.TEMPERATURE_DAYS - 1L).atStartOfDay());
        var gains = repo.dailyGains(farm, id, today.minusDays(HealthIndexRules.GAIN_DAYS - 1L).atStartOfDay(), end);
        var cases = repo.cases(farm, id, today.minusDays(HealthIndexRules.CASE_DAYS - 1L).atStartOfDay(), end);
        var vaccinations = repo.vaccinations(farm, id, today);
        var scans = repo.skinScans(farm, id,
                today.minusDays(HealthIndexRules.SKIN_SCAN_DAYS - 1L).atStartOfDay(clock.clock().getZone()).toInstant());
        // The latest scan whatever its age, for its photo on the panel.
        var lastScans = repo.skinScans(farm, id, java.time.Instant.EPOCH);
        var watch = watches.barn(farm, id);
        var herd = repo.cattle(farm, id).stream().map(c -> new SlotCattle(c.id(), c.code(), c.breed(), c.sex(), c.slotNo(),
                c.latestWeightKg(), c.lastWeighedAt(), c.latestHealth(), HealthIndexRules.index(temperatures.get(c.id()),
                        gains.get(c.id()), cases.getOrDefault(c.id(), new Cases(null, null, null)), vaccinations.get(c.id()),
                        scans.get(c.id())), lastScans.get(c.id()), watch.getOrDefault(c.id(), Watch.NONE).isolation(),
                watch.getOrDefault(c.id(), Watch.NONE).pending(), watch.getOrDefault(c.id(), Watch.NONE).held(),
                watch.getOrDefault(c.id(), Watch.NONE).waiting())).toList();
        return new BarnSlots(b.id(), b.name(), b.status(), b.capacity(), b.occupancy(), b.layout(), herd,
                herd.stream().filter(c -> c.isolation() != null).count());
    }
}
