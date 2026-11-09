package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Phase;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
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
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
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
    private final FarmCommandGuard guard;
    private final CarePlanRepository repo;
    private final InventoryService inventory;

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
            return repo.create(farm, guard.authorize(farm, true), r);
        });
    }

    @Transactional
    public Template replace(UUID farm, UUID id, TemplateRequest r) {
        UUID actor = guard.lock(farm, true);
        check(r);
        items(farm, r);
        return repo.replace(farm, id, actor, r);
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
        return new Plan(batch, t.id(), t.name(), t.lengthDays(), r.startDate(), t.phases(), t.tasks(), null, null);
    }

    /**
     * Changes only this lot's copy: tasks starting after the new end go, the rest are cut to it, and daily tasks that
     * ran to the old end run to the new one (a milestone stays on its day).
     */
    @Transactional
    public Plan patchPlan(UUID farm, UUID batch, PlanPatch r) {
        guard.lock(farm, true);
        Plan old = plan(farm, batch);
        int days = r.lengthDays();
        var tasks = old.tasks().stream().filter(t -> t.fromDay() <= days).map(t -> {
            boolean daily = t.fromDay() < t.toDay();
            int to = daily && t.toDay() == old.lengthDays() ? days : Math.min(t.toDay(), days);
            return new Task(t.kind(), t.title(), t.time(), t.durationMinutes(), t.fromDay(), to, t.quantity(), t.unit(), t.type(), t.reviewLevel(), t.evidence(),
                    t.feedTypeId(), t.medicationId());
        }).toList();
        check(new TemplateRequest(old.templateName(), days, r.phases(), tasks));
        return repo.updatePlan(farm, batch, days, r.phases(), tasks);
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
            if (t.reviewLevel() != null && !TaskTaxonomy.LEVELS.contains(t.reviewLevel()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Unknown review level");
            if (t.evidence() != null) for (var e : t.evidence())
                if (e == null || !TaskTaxonomy.KINDS.contains(e.kind()) || e.label() == null || e.label().isBlank() || e.label().length() > 80)
                    throw new AppException(ErrorCode.INVALID_INPUT, "Evidence needs a known kind and a label");
        }
        var sorted = r.phases().stream().sorted(Comparator.comparingInt(Phase::fromDay)).toList();
        for (int i = 1; i < sorted.size(); i++)
            if (sorted.get(i).fromDay() <= sorted.get(i - 1).toDay())
                throw new AppException(ErrorCode.INVALID_INPUT, "Phases must not overlap");
    }

    /** A task's feed or medicine is one of the farm's own. */
    private void items(UUID farm, TemplateRequest r) {
        for (Task t : r.tasks()) {
            if (t.feedTypeId() != null && !repo.feedTypeExists(farm, t.feedTypeId()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Feed is not one of this farm's");
            if (t.medicationId() != null && !repo.medicationExists(farm, t.medicationId()))
                throw new AppException(ErrorCode.INVALID_INPUT, "Medicine is not one of this farm's");
        }
    }

    private static void within(int from, int to, int days) {
        if (from > to || to > days) throw new AppException(ErrorCode.INVALID_INPUT, "Days must lie within the template");
    }
}
