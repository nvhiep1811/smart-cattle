package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceRepository.PlanLink;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.AssignRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Day;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lots' care plans handed out day by day ("Giao việc hôm nay"): a date's tasks of every lot whose plan covers it,
 * each suggested to a person of the lot's barns who is free at that time (work kept whole and split so their minutes
 * stay close, counting what they already have that day), and, on the owner's word, made a work task that carries
 * its evidence list.
 */
@Service
@RequiredArgsConstructor
public class CarePlanDayService {
    private static final String VACCINE = "vacc";
    /** The daily care a lot past its method keeps (Quá hạn phương pháp). */
    private static final java.util.Set<String> OVERRUN_CARE = java.util.Set.of("feed", "water", "clean");
    /** The phase a day past the method's end is shown in. */
    static final String OVERRUN = "Quá hạn phương pháp";
    private final FarmCommandGuard guard;
    private final CarePlanRepository plans;
    private final CarePlanDayRepository repo;
    private final AcceptanceService acceptance;
    private final WorkTaskLifecycleService work;
    private final VaccineCatchUpRepository catchUps;

    @Transactional(readOnly = true)
    public Day day(UUID farm, LocalDate date) {
        guard.authorize(farm, false);
        return build(farm, date);
    }

    @Transactional
    public DayItem assign(UUID farm, String key, AssignRequest r) {
        return assign(farm, key, r, List.of());
    }

    /** As assign, the task shared with the lot's other keepers (helpers): either does it, once. */
    @Transactional
    public DayItem assign(UUID farm, String key, AssignRequest r, List<UUID> helpers) {
        return guard.execute(farm, true, "POST", "/care-plans/day/assign", key, r, DayItem.class, () -> {
            DayItem item = find(build(farm, r.date()), r);
            if (item.workTaskId() != null) throw new AppException(ErrorCode.CONFLICT, "This plan item is already handed out");
            // A cancelled task gives its item back.
            for (PlanLink l : acceptance.planLinks(farm, r.date()))
                if (l.batch().equals(r.productionBatchId()) && l.slot().equals(r.slot())) acceptance.releasePlanItem(farm, l.task());
            var at = r.date().atTime(item.time());
            var end = at.plusMinutes(item.durationMinutes());
            String amount = item.quantity() == null ? "" : item.quantity().stripTrailingZeros().toPlainString() + " " + (item.unit() == null ? "" : item.unit()).trim();
            // Where first (the field app takes the place from it), then the lot, its cows and what the work takes.
            var where = repo.barnNames(farm, item.barnIds());
            String note = (where.isEmpty() ? "" : String.join(", ", where) + " · ") + item.lotName() + " · " + item.heads() + " con"
                    + (item.itemName() == null ? "" : " · " + item.itemName())
                    + (amount.isEmpty() ? "" : " · " + amount.trim());
            var task = work.create(farm, "care-plan:" + key,
                    new CreateRequest(item.title(), note, at, end, Priority.NORMAL, r.membershipId(), end));
            acceptance.attachPlanned(farm, task.id(), item.taskType(), item.reviewLevel(), item.evidence(),
                    r.productionBatchId(), r.date(), r.slot(), helpers);
            // The lot's cows being handled keep this dose for later (tiêm bù).
            if (VACCINE.equals(item.taskType())) {
                var planTask = plans.plans(farm).stream().filter(p -> p.productionBatchId().equals(r.productionBatchId()))
                        .flatMap(p -> p.tasks().stream()).filter(t -> (t.time() + "|" + t.title()).equals(r.slot())).findFirst();
                catchUps.hold(farm, r.productionBatchId(), r.date(), r.slot(), item.title(),
                        planTask.map(Task::medicationId).orElse(null), item.quantity(), item.unit(), catchUps.held(farm, r.productionBatchId()));
            }
            return find(build(farm, r.date()), r);
        });
    }

    private static DayItem find(Day day, AssignRequest r) {
        return day.items().stream().filter(i -> i.productionBatchId().equals(r.productionBatchId()) && i.slot().equals(r.slot()))
                .findFirst().orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "No such task on this day of the lot's plan"));
    }

    private Day build(UUID farm, LocalDate date) {
        Map<String, PlanLink> live = new HashMap<>();
        for (PlanLink l : acceptance.planLinks(farm, date))
            if (!l.status().equals("CANCELLED")) live.put(l.batch() + "|" + l.slot(), l);
        record Draft(Plan plan, CarePlanDayRepository.Lot lot, int day, Task task, String slot) {}
        var drafts = new ArrayList<Draft>();
        for (Plan p : plans.plans(farm)) {
            int day = (int) ChronoUnit.DAYS.between(p.startDate(), date) + 1;
            if (day < 1) continue;
            if (!repo.running(farm, p.productionBatchId())) continue;
            var lot = repo.lot(farm, p.productionBatchId());
            // Quá hạn phương pháp: past its last day a lot that still has cows keeps that day's daily care (feeding,
            // water, cleaning), not its checks, doses or marks, until the last cow leaves; the method is not changed.
            boolean over = day > p.lengthDays();
            if (over && lot.heads() == 0) continue;
            for (Task t : p.tasks())
                if (over ? OVERRUN_CARE.contains(TaskTaxonomy.ofPlanTask(t.kind().name(), t.title(), t.type())) && t.on(p.lengthDays())
                         : t.on(day))
                    drafts.add(new Draft(p, lot, day, t, t.time() + "|" + t.title()));
        }
        drafts.sort(Comparator.comparing((Draft d) -> d.task().time()).thenComparing(d -> d.lot().name()));

        // Suggestions: each open item to the least loaded person of its lot's barns who is free for its whole window;
        // nobody free means no suggestion, so the owner picks rather than meets a time conflict.
        Map<UUID, Integer> load = new HashMap<>(repo.minutes(farm, date));
        Map<UUID, List<CarePlanDayRepository.Window>> busy = new HashMap<>(repo.busy(farm, date));
        Map<List<UUID>, List<UUID>> people = new HashMap<>();
        var items = new ArrayList<DayItem>();
        for (Draft d : drafts) {
            var link = live.get(d.plan().productionBatchId() + "|" + d.slot());
            UUID suggested = link == null ? null : link.assignee();
            if (link == null) {
                var candidates = people.computeIfAbsent(d.lot().barns(), b -> repo.barnPeople(farm, b));
                var at = date.atTime(d.task().time());
                var window = new CarePlanDayRepository.Window(at, at.plusMinutes(d.task().durationMinutes()));
                suggested = candidates.stream()
                        .filter(m -> busy.getOrDefault(m, List.of()).stream().noneMatch(window::overlaps))
                        .min(Comparator.comparingInt((UUID m) -> load.getOrDefault(m, 0))).orElse(null);
                if (suggested != null) {
                    load.merge(suggested, d.task().durationMinutes(), Integer::sum);
                    busy.computeIfAbsent(suggested, k -> new ArrayList<>()).add(window);
                }
            }
            String typeKey = TaskTaxonomy.ofPlanTask(d.task().kind().name(), d.task().title(), d.task().type());
            var type = TaskTaxonomy.type(typeKey).orElseThrow();
            // A vaccine is not given to cows being handled for sickness: they are left out and get it later.
            List<VaccineCatchUpRepository.Held> held = VACCINE.equals(type.key())
                    ? catchUps.held(farm, d.plan().productionBatchId()) : List.of();
            int heads = d.lot().heads() - (int) held.stream().filter(VaccineCatchUpRepository.Held::atBarn).count();
            String phase = d.plan().phases().stream().filter(p -> p.fromDay() <= d.day() && d.day() <= p.toDay())
                    .map(CarePlanDtos.Phase::name).findFirst().orElse(d.day() > d.plan().lengthDays() ? OVERRUN : null);
            items.add(new DayItem(d.plan().productionBatchId(), d.lot().name(), d.day(), d.plan().lengthDays(), phase, d.slot(),
                    d.task().kind(), d.task().title(), d.task().time(), d.task().durationMinutes(), d.task().quantity(), d.task().unit(),
                    repo.itemName(farm, d.task().feedTypeId(), d.task().medicationId()),
                    heads, d.lot().barns(), type.key(),
                    d.task().reviewLevel() == null ? type.reviewLevel() : d.task().reviewLevel(),
                    d.task().evidence() == null ? type.evidence() : d.task().evidence(), suggested,
                    link == null ? null : link.task(), link == null ? null : link.assignee(), link == null ? null : link.status(),
                    held.stream().map(VaccineCatchUpRepository.Held::code).toList(),
                    link == null ? List.of() : link.helpers()));
        }
        return new Day(date, items);
    }
}
