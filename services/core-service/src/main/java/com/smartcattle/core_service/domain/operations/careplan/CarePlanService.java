package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Phase;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanEdit;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanPatch;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TaskKind;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Template;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TemplateRequest;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.SupplyCheck;
import com.smartcattle.core_service.domain.operations.inventory.InventoryService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Care templates (phương pháp chăm sóc): owners write them and apply them to lots; owners and workers read.
 * A lot keeps a copy of the template as applied.
 */
@Service
@RequiredArgsConstructor
public class CarePlanService {
    /** A feeding's ration: whole bags a head each meal (design: bao nguyên, 2026-11-15). */
    public static final String RATION_UNIT = "bao/con";
    private final FarmCommandGuard guard;
    private final CarePlanRepository repo;
    private final InventoryService inventory;
    private final OperationsClock clock;

    @Transactional(readOnly = true)
    public List<Template> templates(UUID farm, String scope) {
        guard.authorize(farm, false);
        if (!"LOT".equals(scope) && !"CATTLE".equals(scope)) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown scope");
        return repo.templates(farm, scope);
    }

    @Transactional(readOnly = true)
    public Template template(UUID farm, UUID id) {
        guard.authorize(farm, false);
        return repo.template(farm, id);
    }

    @Transactional
    public Template create(UUID farm, String key, TemplateRequest r) {
        return guard.execute(farm, true, "POST", "/care-templates", key, r, Template.class, () -> {
            check(r);
            items(farm, r);
            return repo.create(farm, guard.authorize(farm, true), r.snapped());
        });
    }

    @Transactional
    public Template replace(UUID farm, UUID id, TemplateRequest r) {
        UUID actor = guard.lock(farm, true);
        check(r);
        items(farm, r);
        return repo.replace(farm, id, actor, r.snapped());
    }

    @Transactional
    public void delete(UUID farm, UUID id) {
        guard.lock(farm, true);
        repo.delete(farm, id);
    }

    @Transactional(readOnly = true)
    public List<Plan> plans(UUID farm) {
        guard.authorize(farm, false);
        return repo.plans(farm);
    }

    @Transactional(readOnly = true)
    public Plan plan(UUID farm, UUID batch) {
        guard.authorize(farm, false);
        return repo.plan(farm, batch)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }

    @Transactional
    public Plan apply(UUID farm, UUID batch, PlanRequest r) {
        UUID actor = guard.lock(farm, true);
        if (!repo.batchExists(farm, batch))
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
        if (!"LOT".equals(repo.template(farm, r.templateId()).scope()))
            throw new AppException(ErrorCode.INVALID_INPUT, "A treatment protocol is applied to a sick cow, not a lot");
        // A plan whose first day the stock cannot feed is not put on: receive first.
        if (inventory.supplyCheck(farm, batch, candidate(farm, batch, r)).blocked())
            throw new AppException(ErrorCode.CONFLICT, "The stock runs short on the plan's first day; receive it first");
        return repo.apply(farm, batch, repo.template(farm, r.templateId()), r.startDate(), actor);
    }

    /** What the plan would take from the stock for the lot, without putting it on (owner only). */
    @Transactional(readOnly = true)
    public SupplyCheck supplies(UUID farm, UUID batch, PlanRequest r) {
        guard.authorize(farm, true);
        if (!repo.batchExists(farm, batch))
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
        return inventory.supplyCheck(farm, batch, candidate(farm, batch, r));
    }

    private Plan candidate(UUID farm, UUID batch, PlanRequest r) {
        Template t = repo.template(farm, r.templateId());
        return new Plan(batch, t.id(), t.name(), t.lengthDays(), r.startDate(), t.phases(), t.tasks(), null, null, false, null);
    }

    /**
     * Changes only this lot's copy: tasks starting after the new end go, the rest are cut to it, and repeating tasks
     * that ran to the old end (no time of theirs fit after it) run to the new one, on their own step (a milestone stays
     * on its day).
     */
    @Transactional
    public Plan patchPlan(UUID farm, UUID batch, PlanPatch r) {
        guard.lock(farm, true);
        Plan old = plan(farm, batch);
        int days = r.lengthDays();
        var tasks = old.tasks().stream().filter(t -> t.fromDay() <= days).map(t -> {
            boolean repeats = t.fromDay() < t.toDay();
            return t.until(repeats && t.toDay() + t.every() > old.lengthDays() ? days : Math.min(t.toDay(), days));
        }).toList();
        check(new TemplateRequest(old.templateName(), days, r.phases(), tasks));
        return repo.updatePlan(farm, batch, days, r.phases(), tasks);
    }

    /**
     * Owner only: one stretch of the lot's plan changed, from today on (days gone by keep what was done). A change to the
     * cows' work (not a sale, not a barn chore) makes the lot differ from its method: the first time, the lot is split
     * off onto a method of its own, which the owner names (409 CARE_PLAN_NEW_METHOD_NAME_REQUIRED without a name); from
     * then on its changes write through to that method. Only such a change reaches past the lot's last day, and the
     * plan grows to it.
     */
    @Transactional
    public Plan edit(UUID farm, String key, UUID batch, PlanEdit r) {
        return guard.execute(farm, true, "POST", "/production-batches/{id}/care-plan/edits", key, r, Plan.class, () -> {
            UUID actor = guard.authorize(farm, true);
            Plan old = plan(farm, batch);
            int today = (int) ChronoUnit.DAYS.between(old.startDate(), clock.now().toLocalDate()) + 1;
            if (r.slot() == null && r.task() == null)
                throw new AppException(ErrorCode.INVALID_INPUT, "Say which task to change, or the task to add");
            if (r.fromDay() > r.toDay() || r.fromDay() < today)
                throw new AppException(ErrorCode.INVALID_INPUT, "Only days from today on are changed");
            Task row = r.slot() == null ? null
                    : old.tasks().stream().filter(t -> PlanEdits.slot(t).equals(r.slot())).findFirst()
                            .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "No such task in the lot's plan"));
            boolean cows = onCows(row) || onCows(r.task());
            if (r.toDay() > old.lengthDays() && !cows)
                throw new AppException(ErrorCode.INVALID_INPUT, "Days must lie within the lot's plan");
            int days = Math.max(old.lengthDays(), r.toDay());
            var phases = old.phases().stream().map(p -> p.toDay() == old.lengthDays()
                    ? new Phase(p.name(), p.fromDay(), days, p.color(), p.note()) : p).toList();
            var changed = new TemplateRequest(old.templateName(), days, phases,
                    PlanEdits.edit(old.tasks(), r.slot(), r.fromDay(), r.toDay(), r.task()));
            if (changed.tasks().equals(old.tasks()) && days == old.lengthDays()) return old;
            check(changed);
            items(farm, changed);
            if (cows && !old.ownMethod()) {
                if (r.newMethodName() == null || r.newMethodName().isBlank())
                    throw new AppException(ErrorCode.CARE_PLAN_NEW_METHOD_NAME_REQUIRED);
                repo.split(farm, batch, actor, r.newMethodName(), old, days, phases, changed.tasks());
            } else if (cows) {
                repo.writeThrough(farm, old.templateId(), actor, days, phases, changed.tasks());
            }
            return repo.updatePlan(farm, batch, days, phases, changed.tasks());
        });
    }

    /** The plan items an edit touched, for its handed-out work: its row's and its new task's slot, on its days. */
    public static BiPredicate<LocalDate, String> touched(Plan plan, PlanEdit r) {
        String now = r.task() == null ? null : PlanEdits.slot(r.task());
        return (date, slot) -> {
            long day = ChronoUnit.DAYS.between(plan.startDate(), date) + 1;
            return day >= r.fromDay() && day <= r.toDay() && (slot.equals(r.slot()) || slot.equals(now));
        };
    }

    /** Work on the lot's cows (Bò), which makes up the way of raising; a sale is an event, not part of the method. */
    private static boolean onCows(Task t) {
        if (t == null) return false;
        String type = TaskTaxonomy.ofPlanTask(t.kind().name(), t.title(), t.type());
        return !"sell".equals(type) && TaskTaxonomy.type(type).map(x -> "cow".equals(x.subject())).orElse(false);
    }

    @Transactional
    public void removePlan(UUID farm, UUID batch) {
        guard.lock(farm, true);
        if (!repo.removePlan(farm, batch))
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }

    /**
     * Every phase and task falls inside the template's days, and phases do not overlap. A treatment protocol has its
     * protocol (known signs, judged within its days) and no feeding or watering; a lot method has none.
     */
    static void check(TemplateRequest r) {
        int days = r.lengthDays();
        if (r.scopeOrLot().equals("CATTLE")) {
            if (r.protocol() == null) throw new AppException(ErrorCode.INVALID_INPUT, "A treatment protocol says what it treats");
            if (r.protocol().assessDay() != null && r.protocol().assessDay() > days)
                throw new AppException(ErrorCode.INVALID_INPUT, "The case is judged within the protocol's days");
            if (r.protocol().signs() != null) HealthSigns.triage(r.protocol().signs(), null);
            if (r.tasks().stream().anyMatch(t -> t.kind() == TaskKind.FEED || t.kind() == TaskKind.WATER))
                throw new AppException(ErrorCode.INVALID_INPUT, "A treatment protocol has no feeding or watering");
        } else if (r.protocol() != null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Only a treatment protocol has a protocol");
        }
        for (Phase p : r.phases()) within(p.fromDay(), p.toDay(), days);
        for (Task t : r.tasks()) {
            within(t.fromDay(), t.toDay(), days);
            if (t.type() != null && TaskTaxonomy.type(t.type()).isEmpty())
                throw new AppException(ErrorCode.INVALID_INPUT, "Unknown task type");
            // A protocol's treat items are its case's; a lot's plan never culls or treats (lot medicine is deworm).
            if (t.type() != null && TaskTaxonomy.CASE_ONLY.contains(t.type())
                    && !(r.scopeOrLot().equals("CATTLE") && t.type().equals("treat")))
                throw new AppException(ErrorCode.INVALID_INPUT, "Tiêu huỷ and Điều trị are given from the cow's case");
            if (t.reviewLevel() != null && !TaskTaxonomy.LEVELS.contains(t.reviewLevel()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Unknown review level");
            if (isFeed(t) && t.quantity() != null
                    && (t.quantity().stripTrailingZeros().scale() > 0 || !RATION_UNIT.equals(t.unit())))
                throw new AppException(ErrorCode.INVALID_INPUT, "A ration is whole bags a head each meal (bao/con)");
            if (t.evidence() != null) for (var e : t.evidence())
                if (e == null || !TaskTaxonomy.asked(e.kind()) || e.label() == null || e.label().isBlank() || e.label().length() > 80)
                    throw new AppException(ErrorCode.INVALID_INPUT, "Evidence needs a known kind and a label");
        }
        if (PlanEdits.clash(r.tasks()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Two tasks of the same time and name fall on one day");
        var sorted = r.phases().stream().sorted(Comparator.comparingInt(Phase::fromDay)).toList();
        for (int i = 1; i < sorted.size(); i++)
            if (sorted.get(i).fromDay() <= sorted.get(i - 1).toDay())
                throw new AppException(ErrorCode.INVALID_INPUT, "Phases must not overlap");
    }

    /** A task's feed or medicine is one of the farm's own; a ration's feed is counted in bags. */
    private void items(UUID farm, TemplateRequest r) {
        for (Task t : r.tasks()) {
            if (t.feedTypeId() != null && !repo.feedInBags(farm, t.feedTypeId()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Feed is not one of this farm's counted in bags");
            if (t.medicationId() != null && !repo.medicationExists(farm, t.medicationId()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Medicine is not one of this farm's");
        }
    }

    private static boolean isFeed(Task t) {
        return "feed".equals(TaskTaxonomy.ofPlanTask(t.kind().name(), t.title(), t.type()));
    }

    private static void within(int from, int to, int days) {
        if (from > to || to > days) throw new AppException(ErrorCode.INVALID_INPUT, "Days must lie within the template");
    }
}
