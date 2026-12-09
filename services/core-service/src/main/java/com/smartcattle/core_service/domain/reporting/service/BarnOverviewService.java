package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.AttentionCattle;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.BarnSummary;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.FarmSummary;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.Overview;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.WeeklyGain;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.reporting.repository.BarnOverviewRepository;
import com.smartcattle.core_service.domain.reporting.repository.BarnOverviewRepository.Cases;
import com.smartcattle.core_service.domain.reporting.repository.BarnOverviewRepository.Gain;
import com.smartcattle.core_service.domain.reporting.repository.BarnOverviewRepository.Weight;
import com.smartcattle.core_service.domain.reporting.repository.BarnSlotReadRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDayService;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BarnOverviewService {
    public static final int MAX_DAYS = 90;
    private static final int GAIN_DAYS = 30;
    private static final int WEEKS = 8;
    private static final int UNASSIGNED_CODES = 5;

    private final FarmCommandGuard guard;
    private final BarnOverviewRepository repo;
    private final OperationsClock clock;
    private final BarnSlotReadRepository slots;
    private final CarePlanDayService planDays;

    /** Owners and field workers of the farm; health counts cover the last {@code days} days including today. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(UUID farm, int days) {
        guard.authorize(farm, false);
        if (days < 1 || days > MAX_DAYS) throw new AppException(ErrorCode.INVALID_INPUT, "days must be between 1 and " + MAX_DAYS);
        LocalDate today = clock.now().toLocalDate();
        LocalDate healthFrom = today.minusDays(days - 1L);
        var end = today.plusDays(1).atStartOfDay();

        var attention = repo.attention(farm, healthFrom.atStartOfDay(), end);
        var cases = repo.cases(farm, healthFrom.atStartOfDay(), end);
        var weights = repo.weights(farm);
        var care = new HashMap<>(repo.careDue(farm, today.atStartOfDay(), end));
        for (var item : planDays.day(farm, today).items()) {
            if (item.workTaskId() != null) continue;
            for (UUID barnId : item.barnIds()) care.merge(barnId, 1L, Long::sum);
        }
        var occupied = slots.occupied(farm);

        List<BarnSummary> barns = new ArrayList<>();
        int barnCount = 0;
        long capacity = 0, occupancy = 0;
        for (var b : repo.barns(farm)) {
            if (b.status() == BarnStatus.ACTIVE) {
                barnCount++;
                capacity += b.capacity();
                occupancy += b.occupancy();
            }
            List<AttentionCattle> flagged = attention.stream().filter(a -> b.id().equals(a.barnId())).map(a -> a.cattle()).toList();
            Cases c = cases.getOrDefault(b.id(), new Cases(0, 0));
            Weight w = weights.getOrDefault(b.id(), new Weight(null, null));
            barns.add(new BarnSummary(b.id(), b.name(), b.status(), b.capacity(), b.occupancy(), b.description(), flagged,
                    c.total(), c.severe(), w.average(), w.lastWeighedAt(), care.getOrDefault(b.id(), 0L), b.layout(),
                    occupied.getOrDefault(b.id(), List.of()), b.lotId(), b.intakePending()));
        }

        long severe = attention.stream().filter(a -> a.cattle().severity() == Severity.SEVERE).count();
        LocalDate gainFrom = today.minusDays(GAIN_DAYS - 1L);
        var farmSummary = new FarmSummary(barnCount, capacity, occupancy, severe, attention.size() - severe,
                repo.unassignedCount(farm), repo.unassignedCodes(farm, UNASSIGNED_CODES),
                repo.dailyGain(farm, gainFrom.atStartOfDay(), end),
                repo.dailyGain(farm, gainFrom.minusDays(GAIN_DAYS).atStartOfDay(), gainFrom.atStartOfDay()),
                weekly(farm, today));
        return new Overview(today, healthFrom, farmSummary, barns);
    }

    /** Eight 7-day buckets ending today; each is the mean per-weigh-in gain inside it, or null without weigh-ins. */
    private List<WeeklyGain> weekly(UUID farm, LocalDate today) {
        LocalDate start = today.minusDays(WEEKS * 7L - 1);
        BigDecimal[] sums = new BigDecimal[WEEKS];
        int[] counts = new int[WEEKS];
        for (Gain g : repo.weighInGains(farm, start.atStartOfDay(), today.plusDays(1).atStartOfDay())) {
            int week = (int) (ChronoUnit.DAYS.between(start, g.day()) / 7);
            sums[week] = sums[week] == null ? g.kgPerDay() : sums[week].add(g.kgPerDay());
            counts[week]++;
        }
        List<WeeklyGain> out = new ArrayList<>();
        for (int i = 0; i < WEEKS; i++) {
            out.add(new WeeklyGain(start.plusDays(i * 7L),
                    counts[i] == 0 ? null : sums[i].divide(BigDecimal.valueOf(counts[i]), 2, RoundingMode.HALF_UP)));
        }
        return out;
    }
}
