package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.CowEconomics;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.HerdCow;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.LotEconomics;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.LotHerd;
import com.smartcattle.core_service.domain.reporting.repository.LotEconomicsRepository;
import com.smartcattle.core_service.domain.reporting.repository.LotEconomicsRepository.Member;
import com.smartcattle.core_service.domain.reporting.repository.LotEconomicsRepository.Weigh;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mô phỏng lãi: a lot's numbers cow by cow. Each cow counts from the day it joined the lot to the day it left it (sold,
 * exited, moved) or today: its purchase, its weighings and own gain, its own expenses, and its equal part of each lot
 * expense among the cows in the lot that day. Barn and farm-wide expenses are not split into cows here.
 */
@Service
@RequiredArgsConstructor
public class LotEconomicsService {
    static final int PRICE_HISTORY = 24;

    private final FarmCommandGuard guard;
    private final LotEconomicsRepository repo;
    private final OperationsClock clock;
    private final SubscriptionFeatureGuard subscriptions;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LotHerd herd(UUID farm, UUID lotId) {
        guard.authorize(farm, true);
        requireLot(farm, lotId);
        var members = repo.members(farm, lotId);
        return new LotHerd(List.copyOf(herdById(farm, members, clock.now().toLocalDate()).values()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LotEconomics economics(UUID farm, UUID lotId) {
        guard.authorize(farm, true);
        subscriptions.requireCapability(farm, Capability.LOT_PROFIT);
        var lot = requireLot(farm, lotId);
        LocalDate today = clock.now().toLocalDate();
        List<Member> members = repo.members(farm, lotId);
        List<UUID> ids = members.stream().map(Member::id).toList();
        Map<UUID, LocalDate[]> spans = new HashMap<>();
        for (Member m : members) spans.put(m.id(), new LocalDate[] {m.from().toLocalDate(), end(m, today)});

        Map<UUID, BigDecimal> shared = new HashMap<>();
        for (var e : repo.lotExpenses(farm, lotId)) {
            var present = members.stream().filter(m -> in(spans.get(m.id()), e.on(), m.to() != null || m.soldOn() != null || m.exitedOn() != null)).toList();
            if (present.isEmpty()) continue;
            BigDecimal each = e.amount().divide(BigDecimal.valueOf(present.size()), 2, RoundingMode.HALF_UP);
            for (Member m : present) shared.merge(m.id(), each, BigDecimal::add);
        }
        Map<UUID, BigDecimal> direct = new HashMap<>();
        for (var e : repo.cowExpenses(farm, ids)) {
            var span = spans.get(e.cattle());
            if (!e.on().isBefore(span[0]) && !e.on().isAfter(span[1])) direct.merge(e.cattle(), e.amount(), BigDecimal::add);
        }
        var herd = herdById(farm, members, today);
        var cows = new ArrayList<CowEconomics>();
        for (Member m : members) {
            HerdCow cow = herd.get(m.id());
            cows.add(new CowEconomics(cow.cattleId(), cow.code(), cow.status(), cow.joinedOn(), cow.leftOn(),
                    cow.intakeDate(), cow.intakeWeightKg(), m.purchase(), cow.lastWeightKg(), cow.lastWeighedOn(),
                    cow.adgKgPerDay(), cow.weighIns(), cow.soldOn(), cow.saleWeightKg(), m.salePrice(), m.saleAmount(),
                    cow.exitedOn(), cow.exitType(), direct.getOrDefault(m.id(), BigDecimal.ZERO),
                    shared.getOrDefault(m.id(), BigDecimal.ZERO), cow.healthCases(), cow.bornOn()));
        }

        var plan = repo.plan(farm, lotId);
        BigDecimal feed = plan.map(p -> feedPerHeadDay(p, repo.feedTasks(farm, lotId), today)).orElse(null);
        return new LotEconomics(lotId, lot.name(), lot.status(), lot.start(), lot.expectedEnd(), today,
                plan.map(LotEconomicsRepository.Plan::lengthDays).orElse(null), feed, cows, repo.priceHistory(farm, PRICE_HISTORY),
                repo.feedKg(farm, lotId));
    }

    private LotEconomicsRepository.Lot requireLot(UUID farm, UUID lot) {
        return repo.lot(farm, lot).orElseThrow(() ->
                new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }

    private Map<UUID, HerdCow> herdById(UUID farm, List<Member> members, LocalDate today) {
        List<UUID> ids = members.stream().map(Member::id).toList();
        Map<UUID, List<LotEconomicsRepository.Opened>> cases = new HashMap<>();
        for (var c : repo.cases(farm, ids)) cases.computeIfAbsent(c.cattle(), id -> new ArrayList<>()).add(c);
        Map<UUID, List<Weigh>> weighs = new HashMap<>();
        for (var w : repo.weighIns(farm, ids)) weighs.computeIfAbsent(w.cattle(), id -> new ArrayList<>()).add(w);

        Map<UUID, HerdCow> herd = new LinkedHashMap<>();
        for (Member m : members) {
            LocalDate from = m.from().toLocalDate();
            LocalDate to = end(m, today);
            var points = new ArrayList<Weigh>();
            if (m.intakeDate() != null && m.intakeKg() != null && !m.intakeDate().isBefore(from.minusDays(1))) {
                points.add(new Weigh(m.id(), m.intakeDate(), m.intakeKg()));
            }
            int inLot = 0;
            for (var w : weighs.getOrDefault(m.id(), List.of())) {
                if (!w.on().isBefore(from) && !w.on().isAfter(to)) {
                    points.add(w);
                    inLot++;
                }
            }
            Weigh first = points.isEmpty() ? null : points.getFirst();
            Weigh last = points.isEmpty() ? null : points.getLast();
            long days = first == null ? 0 : ChronoUnit.DAYS.between(first.on(), last.on());
            BigDecimal adg = days > 0
                    ? last.kg().subtract(first.kg()).divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP) : null;
            int healthCases = (int) cases.getOrDefault(m.id(), List.of()).stream()
                    .filter(c -> !c.on().isBefore(from) && !c.on().isAfter(to)).count();
            herd.put(m.id(), new HerdCow(m.id(), m.code(), m.status(), from, left(m), m.intakeDate(), m.intakeKg(),
                    last == null ? null : last.kg(), last == null ? null : last.on(), adg, inLot,
                    m.soldOn(), m.saleKg(), m.exitedOn(), m.exitType(), healthCases, m.bornOn()));
        }
        return herd;
    }

    /** The day the cow's time in the lot ends: sold, exited, moved out, else today. */
    private static LocalDate end(Member m, LocalDate today) {
        if (m.soldOn() != null) return m.soldOn();
        if (m.exitedOn() != null) return m.exitedOn();
        return m.to() != null ? m.to().toLocalDate() : today;
    }

    private static LocalDate left(Member m) {
        return m.soldOn() != null ? m.soldOn() : m.exitedOn() != null ? m.exitedOn() : m.to() == null ? null : m.to().toLocalDate();
    }

    /** In the lot that day: from its first day; up to today while in it, before the day it left otherwise. */
    private static boolean in(LocalDate[] span, LocalDate day, boolean left) {
        return !day.isBefore(span[0]) && (left ? day.isBefore(span[1]) : !day.isAfter(span[1]));
    }

    /** The plan's feed a head a day, averaged over its days from today to its end (its whole length once over). */
    static BigDecimal feedPerHeadDay(LotEconomicsRepository.Plan plan, List<LotEconomicsRepository.FeedTask> tasks, LocalDate today) {
        if (tasks.isEmpty()) return null;
        int day = (int) ChronoUnit.DAYS.between(plan.start(), today) + 1;
        int from = day >= 1 && day <= plan.lengthDays() ? day : 1;
        BigDecimal sum = BigDecimal.ZERO;
        for (int d = from; d <= plan.lengthDays(); d++)
            for (var t : tasks)
                if (t.on(d)) sum = sum.add(t.kgPerHead().multiply(t.pricePerKg()));
        return sum.divide(BigDecimal.valueOf(plan.lengthDays() - from + 1L), 0, RoundingMode.HALF_UP);
    }
}
