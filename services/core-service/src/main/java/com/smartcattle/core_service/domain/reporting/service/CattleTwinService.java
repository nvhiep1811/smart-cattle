package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndex;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.SlotCattle;
import com.smartcattle.core_service.domain.reporting.repository.CattleTwinRepository;
import com.smartcattle.core_service.domain.reporting.repository.CowWatchRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.BarnRef;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Case;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.CattleTwin;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Feed;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.FeedDay;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Gain;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Intake;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Lesion;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Scan;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Vaccinations;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Weight;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The cow's digital twin: identity, the readings around its model, history and what comes next, read in one
 * snapshot. The health index and the barn neighbours come from the barn's slot read, so both pages agree.
 */
@Service
@RequiredArgsConstructor
public class CattleTwinService {
    static final int FEED_DAYS = 7;
    private final FarmCommandGuard guard;
    private final CattleTwinRepository repo;
    private final CowWatchRepository watches;
    private final BarnSlotReadService barns;
    private final OperationsClock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CattleTwin twin(UUID farm, UUID id) {
        guard.authorize(farm, false);
        var base = repo.base(farm, id).orElseThrow(CattleNotFoundException::new);
        LocalDateTime now = clock.now();
        LocalDate today = now.toLocalDate();

        HealthIndex index = null;
        UUID previous = null, next = null;
        BigDecimal barnAverage = null;
        int headcount = 0;
        if (base.barnId() != null) {
            List<SlotCattle> herd = barns.slots(farm, base.barnId()).cattle();
            headcount = herd.size();
            for (int i = 0; i < herd.size(); i++) {
                if (!herd.get(i).id().equals(id)) continue;
                index = herd.get(i).healthIndex();
                if (i > 0) previous = herd.get(i - 1).id();
                if (i < herd.size() - 1) next = herd.get(i + 1).id();
            }
            barnAverage = average(herd.stream().map(cow -> cow.healthIndex())
                    .filter(h -> h.dailyGain() != null).map(h -> h.dailyGain().kgPerDay()).toList());
        }

        List<Weight> weights = new ArrayList<>();
        if (base.entryDate() != null && base.intakeWeightKg() != null)
            weights.add(new Weight(base.entryDate().atStartOfDay(), base.intakeWeightKg()));
        weights.addAll(repo.weighIns(farm, id, 60));

        List<Case> cases = repo.cases(farm, id, 10);
        var watch = watches.cow(farm, id);
        LocalDateTime counted = cases.isEmpty() ? null : repo.lastCountedReport(farm, id);
        boolean following = counted != null && !counted.toLocalDate().isBefore(today.minusDays(HealthIndexRules.CASE_DAYS - 1L));

        return new CattleTwin(base.id(), base.code(), base.breed(), base.sex(), ageMonths(base, today), base.status(),
                base.barnId() == null ? null : new BarnRef(base.barnId(), base.barnName(), base.barnPurpose()),
                base.slotNo(), new Intake(base.entryDate(), base.intakeWeightKg(), base.source()),
                base.entryDate() == null ? null : (int) ChronoUnit.DAYS.between(base.entryDate(), today),
                previous, next, index, repo.temperatures(farm, id, 4), weights, repo.weighInCount(farm, id),
                new Gain(index == null || index.dailyGain() == null ? null : index.dailyGain().kgPerDay(),
                        HealthIndexRules.TARGET_DAILY_GAIN, barnAverage),
                base.barnId() == null || headcount == 0 ? null : feed(farm, base.barnId(), headcount, today),
                repo.scans(farm, id, 30), lesions(repo.locatedScans(farm, id)), following, cases,
                new Vaccinations(repo.given(farm, id, 5), repo.due(farm, id, 5)),
                repo.upcoming(farm, id, base.barnId(), now, 6), repo.works(farm, id, 20), watch.isolation(), watch.pending(),
                watch.held(), watch.waiting());
    }

    private Integer ageMonths(CattleTwinRepository.Base base, LocalDate today) {
        if (base.birthDate() != null) return (int) Period.between(base.birthDate(), today).toTotalMonths();
        if (base.estimatedAgeMonths() == null || base.entryDate() == null) return null;
        // Match the cattle filter: estimated age is anchored at intake, not profile creation.
        LocalDate estimatedBirth = base.entryDate().minusMonths(base.estimatedAgeMonths());
        return (int) Period.between(estimatedBirth, today).toTotalMonths();
    }

    private Feed feed(UUID farm, UUID barn, int headcount, LocalDate today) {
        LocalDate from = today.minusDays(FEED_DAYS - 1L);
        Map<LocalDate, BigDecimal> kg = repo.barnFeed(farm, barn, from, today);
        BigDecimal heads = BigDecimal.valueOf(headcount);
        List<FeedDay> days = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        boolean complete = true;
        for (LocalDate d = from; !d.isAfter(today); d = d.plusDays(1)) {
            BigDecimal day = kg.getOrDefault(d, BigDecimal.ZERO);
            if (day == null) complete = false;
            else total = total.add(day);
            days.add(new FeedDay(d, day == null ? null : day.divide(heads, 2, RoundingMode.HALF_UP)));
        }
        return new Feed(headcount, complete
                ? total.divide(heads.multiply(BigDecimal.valueOf(FEED_DAYS)), 2, RoundingMode.HALF_UP) : null, days);
    }

    /** Group placed scans (latest first) by side and region; the most recently scanned lesion is number 1. */
    static List<Lesion> lesions(List<Scan> located) {
        Map<String, List<Scan>> groups = new LinkedHashMap<>();
        for (Scan s : located)
            groups.computeIfAbsent(s.location().side() + ":" + s.location().region(), k -> new ArrayList<>()).add(s);
        List<Lesion> out = new ArrayList<>();
        for (List<Scan> group : groups.values()) {
            Scan latest = group.get(0);
            out.add(new Lesion(out.size() + 1, latest.location().side(), latest.location().region(), group.size(),
                    latest.id(), latest.analyzedAt(), latest.label(), latest.confidence(), latest.recordedBy(),
                    latest.location().x(), latest.location().y()));
        }
        return out;
    }

    private static BigDecimal average(List<BigDecimal> values) {
        if (values.isEmpty()) return null;
        return values.stream().reduce(BigDecimal.ZERO, (sum, value) -> sum.add(value))
                .divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }
}
