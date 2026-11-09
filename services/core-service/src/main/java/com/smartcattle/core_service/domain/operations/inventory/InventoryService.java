package com.smartcattle.core_service.domain.operations.inventory;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.Consumer;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ItemKind;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.Movement;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRecord;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.MovementRequest;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.StockItem;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.SupplyCheck;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.SupplyLine;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanRepository;
import com.smartcattle.core_service.domain.operations.careplan.VaccineCatchUpRepository;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.ConsumerScope;
import com.smartcattle.core_service.domain.operations.inventory.InventoryRepository.StockRow;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-only stock book of feed and medicines: book movements, read stock and how long it lasts. Lots' care plans
 * count ahead: each plan task naming an item uses its per-head amount × the lot's active heads on each of its days
 * left, so the book knows the day stock runs short and how much to buy. A vaccine leaves out the lot's cows being
 * handled for sickness on its day and counts their doses as catch-ups (tiêm bù): undated while they are sick, on their
 * due day once well.
 */
@Service
@RequiredArgsConstructor
public class InventoryService {
    private final FarmCommandGuard guard;
    private final InventoryRepository repo;
    private final OperationsClock clock;
    private final CarePlanRepository plans;
    private final VaccineCatchUpRepository catchUps;

    /** An item's use by lots' plans from today: by date, in total, and today's per lot. */
    private static final class PlanUse {
        final TreeMap<LocalDate, BigDecimal> byDay = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        final Map<UUID, LotUse> lots = new java.util.LinkedHashMap<>();
    }

    /** One lot's use of an item: per day, the amount a head, the tasks and the stock amount; and its total. */
    private static final class LotUse {
        final String name;
        final int heads;
        String doseUnit;
        BigDecimal need = BigDecimal.ZERO;
        final TreeMap<LocalDate, BigDecimal[]> days = new TreeMap<>();
        LotUse(String name, int heads) { this.name = name; this.heads = heads; }

        Consumer consumer(UUID lot, LocalDate today) {
            var next = days.firstEntry();
            BigDecimal[] at = next == null ? null : next.getValue();
            BigDecimal now = next != null && next.getKey().equals(today) ? at[2] : BigDecimal.ZERO;
            return new Consumer(ConsumerScope.LOT, lot, name, now, heads, at == null ? null : at[0],
                    at == null ? null : at[1].intValue(), doseUnit, next == null ? null : next.getKey(), need,
                    days.isEmpty() ? null : days.lastKey());
        }
    }

    @Transactional
    public MovementRecord book(UUID farm, String key, MovementRequest r) {
        return guard.execute(farm, true, "POST", "/inventory/movements", key, r, MovementRecord.class, () -> {
            if (r.movement() != Movement.RECEIPT && r.unitPrice() != null)
                throw new AppException(ErrorCode.INVALID_INPUT, "Only a receipt carries a unit price");
            if (!repo.itemExists(farm, r.kind(), r.itemId()))
                throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
            return repo.insert(farm, guard.authorize(farm, true), r);
        });
    }

    @Transactional(readOnly = true)
    public List<StockItem> stock(UUID farm) {
        guard.authorize(farm, true);
        LocalDate today = clock.now().toLocalDate();
        var consumers = repo.consumers(farm, today);
        var receipts = repo.lastReceipts(farm);
        var rows = repo.stock(farm);
        var use = planUse(farm, today, rows, plans.plans(farm));
        return rows.stream().map(s -> {
            var users = new ArrayList<Consumer>(s.kind() == ItemKind.FEED ? consumers.getOrDefault(s.id(), List.of()) : List.of());
            BigDecimal schedules = users.stream().map(Consumer::dailyQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            PlanUse plan = use.get(s.id());
            if (plan != null) plan.lots.forEach((lot, u) -> users.add(u.consumer(lot, today)));
            BigDecimal todayPlan = plan == null ? BigDecimal.ZERO : plan.byDay.getOrDefault(today, BigDecimal.ZERO);
            BigDecimal daily = users.isEmpty() ? null : schedules.add(todayPlan);
            BigDecimal need = plan == null ? null : plan.total;
            // To buy: the plans' need plus the daily schedules up to the plans' last day, less the stock.
            BigDecimal toBuy = null;
            if (need != null) {
                long horizon = plan.byDay.isEmpty() ? 0 : ChronoUnit.DAYS.between(today, plan.byDay.lastKey()) + 1;
                BigDecimal all = need.add(schedules.multiply(BigDecimal.valueOf(horizon)));
                toBuy = all.subtract(s.onHand() == null ? BigDecimal.ZERO : s.onHand()).max(BigDecimal.ZERO);
            }
            return new StockItem(s.kind(), s.id(), s.name(), s.unit(), s.kgPerUnit(), s.referencePrice(), s.onHand(), daily,
                    runsOut(s.onHand(), schedules, plan == null ? new TreeMap<>() : plan.byDay, today), users, receipts.get(s.id()),
                    need, toBuy, plan == null || plan.byDay.isEmpty() ? null : plan.byDay.firstKey());
        }).toList();
    }

    /** What each item is used for by lots' plans from today, in the item's unit (feed amounts are kg per head). */
    private Map<UUID, PlanUse> planUse(UUID farm, LocalDate today, List<StockRow> rows, List<Plan> all) {
        Map<UUID, StockRow> items = new HashMap<>();
        for (StockRow r : rows) items.put(r.id(), r);
        Map<UUID, PlanUse> out = new HashMap<>();
        for (Plan p : all) {
            int day = (int) ChronoUnit.DAYS.between(p.startDate(), today) + 1;
            if (day > p.lengthDays()) continue;
            int heads = plans.heads(farm, p.productionBatchId());
            if (heads == 0) continue;
            LotUse lotUse = null;
            List<VaccineCatchUpRepository.Held> held = null;
            for (Task t : p.tasks()) {
                UUID id = t.feedTypeId() != null ? t.feedTypeId() : t.medicationId();
                StockRow item = id == null ? null : items.get(id);
                if (item == null || t.quantity() == null) continue;
                int from = Math.max(t.fromDay(), Math.max(day, 1)), to = Math.min(t.toDay(), p.lengthDays());
                if (from > to) continue;
                int given = heads;
                BigDecimal later = BigDecimal.ZERO;
                if ("vacc".equals(TaskTaxonomy.ofPlanTask(t.kind().name(), t.title(), t.type()))) {
                    if (held == null) held = catchUps.held(farm, p.productionBatchId());
                    given = heads - (int) held.stream().filter(VaccineCatchUpRepository.Held::atBarn).count();
                    later = t.quantity().multiply(BigDecimal.valueOf((long) held.size() * (to - from + 1)));
                }
                BigDecimal each = t.quantity().multiply(BigDecimal.valueOf(given));
                if (t.feedTypeId() != null && item.kgPerUnit() != null && item.kgPerUnit().signum() > 0)
                    each = each.divide(item.kgPerUnit(), MathContext.DECIMAL64);
                PlanUse u = out.computeIfAbsent(id, k -> new PlanUse());
                BigDecimal span = each.multiply(BigDecimal.valueOf(to - from + 1L));
                u.total = u.total.add(span).add(later);
                String lot = lotUse == null ? plans.lotName(farm, p.productionBatchId()) : lotUse.name;
                int lotHeads = given;
                LotUse mine = u.lots.computeIfAbsent(p.productionBatchId(), k -> new LotUse(lot, lotHeads));
                lotUse = mine;
                if (mine.doseUnit == null) mine.doseUnit = t.unit() != null && !t.unit().isBlank() ? t.unit().trim()
                        : (t.feedTypeId() != null ? "kg" : item.unit()) + "/con";
                mine.need = mine.need.add(span);
                for (int d = from; d <= to; d++) {
                    LocalDate on = p.startDate().plusDays(d - 1L);
                    u.byDay.merge(on, each, BigDecimal::add);
                    BigDecimal[] at = mine.days.computeIfAbsent(on, k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                    at[0] = at[0].add(t.quantity());
                    at[1] = at[1].add(BigDecimal.ONE);
                    at[2] = at[2].add(each);
                }
            }
        }
        // Catch-up doses already kept (tiêm bù): on their due day, or undated while the cow is still sick.
        for (var d : catchUps.pending(farm)) {
            if (!items.containsKey(d.medicationId())) continue;
            PlanUse u = out.computeIfAbsent(d.medicationId(), k -> new PlanUse());
            u.total = u.total.add(d.quantity());
            if (d.dueFrom() != null) u.byDay.merge(d.dueFrom().isBefore(today) ? today : d.dueFrom(), d.quantity(), BigDecimal::add);
        }
        return out;
    }

    /**
     * Before a plan is put on a lot: the plan in place of the lot's current one, next to every other lot's plan and the
     * daily schedules, run day by day against the stock. Caller holds the farm lock and has checked the owner.
     */
    public SupplyCheck supplyCheck(UUID farm, UUID lot, Plan candidate) {
        LocalDate today = clock.now().toLocalDate();
        var rows = repo.stock(farm);
        var schedules = repo.consumers(farm, today);
        var all = new ArrayList<Plan>(plans.plans(farm).stream().filter(p -> !p.productionBatchId().equals(lot)).toList());
        all.add(candidate);
        var use = planUse(farm, today, rows, all);
        LocalDate first = candidate.startDate().isAfter(today) ? candidate.startDate() : today;
        LocalDate end = candidate.startDate().plusDays(candidate.lengthDays());
        int days = (int) Math.max(0, ChronoUnit.DAYS.between(first, end));
        var lines = new ArrayList<SupplyLine>();
        for (StockRow s : rows) {
            PlanUse u = use.get(s.id());
            LotUse mine = u == null ? null : u.lots.get(lot);
            if (mine == null) continue;
            BigDecimal daily = s.kind() == ItemKind.FEED
                    ? schedules.getOrDefault(s.id(), List.of()).stream().map(Consumer::dailyQuantity).reduce(BigDecimal.ZERO, BigDecimal::add)
                    : BigDecimal.ZERO;
            BigDecimal onHand = s.onHand() == null ? BigDecimal.ZERO : s.onHand();
            LocalDate out = runsOut(onHand, daily, u.byDay, today);
            long horizon = u.byDay.isEmpty() ? 0 : ChronoUnit.DAYS.between(today, u.byDay.lastKey()) + 1;
            BigDecimal toBuy = u.total.add(daily.multiply(BigDecimal.valueOf(horizon))).subtract(onHand).max(BigDecimal.ZERO);
            int covered = out == null ? days : (int) Math.max(0, Math.min(days, ChronoUnit.DAYS.between(first, out)));
            boolean blocking = out != null && !out.isAfter(first) && mine.days.containsKey(first);
            lines.add(new SupplyLine(s.kind(), s.id(), s.name(), s.unit(), s.kgPerUnit(), mine.need, s.onHand(), toBuy, out,
                    covered, blocking));
        }
        int heads = plans.heads(farm, lot);
        return new SupplyCheck(first, days, heads, lines.stream().anyMatch(SupplyLine::blocking), lines);
    }

    @Transactional(readOnly = true)
    public PageResponse<MovementRecord> movements(UUID farm, ItemKind kind, UUID item, int page, int size) {
        guard.authorize(farm, true);
        PageResponse.validate(page, size);
        return repo.movements(farm, kind, item, page, size);
    }

    /**
     * The first day the stock no longer covers that day's use: the schedules' daily amount every day plus the plans'
     * use on their days; today once it is used up; null when nothing draws on it.
     */
    static LocalDate runsOut(BigDecimal onHand, BigDecimal daily, TreeMap<LocalDate, BigDecimal> planned, LocalDate today) {
        boolean scheduled = daily != null && daily.signum() > 0;
        if (onHand == null || (!scheduled && planned.isEmpty())) return null;
        if (onHand.signum() <= 0) return today;
        LocalDate last = planned.isEmpty() ? today : planned.lastKey();
        BigDecimal used = BigDecimal.ZERO;
        for (LocalDate d = today; !d.isAfter(last); d = d.plusDays(1)) {
            used = used.add(scheduled ? daily : BigDecimal.ZERO).add(planned.getOrDefault(d, BigDecimal.ZERO));
            if (used.compareTo(onHand) > 0) return d;
        }
        if (!scheduled) return null;
        // After the plans, the schedules alone: the whole days the rest covers.
        BigDecimal left = onHand.subtract(used);
        return last.plusDays(1 + left.divide(daily, 0, RoundingMode.FLOOR).longValueExact());
    }
}
