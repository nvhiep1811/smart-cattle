package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.api.CattleWeighIns;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Target;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.TargetRecord;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRequest;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work done animal by animal ("Đo nhiệt cả chuồng", "Cân định kỳ"): the cows a task covers and one result per cow.
 * A temperature goes into the cow's health log at once (a fever opens its case, as a report would) and a weight into
 * its growth record; the task's evidence becomes the values in cow order, so it is handed in as usual.
 */
@Service
@RequiredArgsConstructor
public class TaskTargetService {
    /** Kinds recorded one value per animal. */
    static final Set<String> PER_ANIMAL = Set.of("temp", "kg", "num");
    private static final Set<String> OPEN = Set.of("OPEN", "RETURNED");
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository tasks;
    private final TaskTargetRepository targets;
    private final HealthService health;
    private final CattleWeighIns weighIns;
    private final OperationsClock clock;

    /** Owner or assignee. Work from a lot's plan or a case lists its cows the first time it is read. */
    @Transactional
    public List<Target> list(UUID farm, UUID task) {
        guard.lock(farm, false);
        var ref = tasks.task(farm, task).orElseThrow(this::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !tenant.getMembershipId().equals(ref.assignee())) throw notFound();
        var found = targets.list(farm, task);
        if (!found.isEmpty()) return found;
        var spec = tasks.spec(farm, task);
        if (spec.isEmpty() || !perAnimal(spec.get().taskType())) return found;
        var scope = targets.scopeCattle(farm, task);
        if (scope.isEmpty()) return found;
        targets.replace(farm, task, scope);
        return targets.list(farm, task);
    }

    /** Owner: names the cows, in order, before anything is recorded. */
    @Transactional
    public List<Target> put(UUID farm, UUID task, List<UUID> cattle) {
        guard.lock(farm, true);
        tasks.task(farm, task).orElseThrow(this::notFound);
        name(farm, task, cattle);
        return targets.list(farm, task);
    }

    /** Caller holds the farm lock: the cows of a task just made (a worker's own report names them). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void name(UUID farm, UUID task, List<UUID> cattle) {
        var spec = tasks.spec(farm, task).orElseThrow(this::notFound);
        // Work for a lot or some cows (a vaccination, a sale weighing) may name its cows too.
        if (!perAnimal(spec.taskType()) && !TaskTaxonomy.type(spec.taskType()).map(t -> t.target().toLowerCase().contains("con")).orElse(false))
            throw new AppException(ErrorCode.INVALID_INPUT, "This work is not done animal by animal");
        if (new HashSet<>(cattle).size() != cattle.size()) throw new AppException(ErrorCode.INVALID_INPUT, "A cow is listed twice");
        if (targets.activeCount(farm, cattle) != cattle.size())
            throw new AppException(ErrorCode.INVALID_INPUT, "Every cow must be active in this farm");
        if (targets.anyDone(farm, task)) throw new AppException(ErrorCode.CONFLICT, "Cows already recorded keep the list");
        targets.replace(farm, task, cattle);
    }

    /** The assignee records one cow, once, while the work is under way. */
    @Transactional
    public Spec record(UUID farm, String key, UUID task, UUID cattle, TargetRecord r) {
        return guard.execute(farm, false, "POST", "/work-tasks/" + task + "/targets/" + cattle, key, r, Spec.class, () -> {
            UUID actor = guard.authorize(farm, false);
            var ref = tasks.task(farm, task).orElseThrow(this::notFound);
            if (!tenant.getMembershipId().equals(ref.assignee())) throw notFound();
            Spec spec = tasks.spec(farm, task).orElseThrow(this::notFound);
            boolean done = targets.lockDone(farm, task, cattle).orElseThrow(this::notFound);
            if (!ref.status().equals("IN_PROGRESS") || !OPEN.contains(spec.review().state()))
                throw new AppException(ErrorCode.CONFLICT, "Cows are recorded while the work is under way");
            if (done) throw new AppException(ErrorCode.CONFLICT, "This cow is recorded already");
            List<Submitted> items = r.items() == null ? List.of() : r.items();
            if (items.isEmpty() == (r.skipped() == null))
                throw new AppException(ErrorCode.INVALID_INPUT, "Give the cow's values or why it was skipped");
            for (Submitted s : items) {
                if (s.index() >= spec.evidence().size() || !PER_ANIMAL.contains(spec.evidence().get(s.index()).kind()))
                    throw new AppException(ErrorCode.INVALID_INPUT, "No per-animal evidence at this index");
                if (!(s.value() instanceof Number)) throw new AppException(ErrorCode.INVALID_INPUT, "One value per cow");
                AcceptanceService.check(spec.evidence().get(s.index()).kind(), s.value());
            }
            var at = clock.now();
            targets.record(farm, task, cattle, items, r.skipped(), actor, at);
            for (Submitted s : items) {
                var value = new BigDecimal(s.value().toString());
                switch (spec.evidence().get(s.index()).kind()) {
                    case "temp" -> health.createHealth(farm, "target:" + task + ":" + cattle + ":" + s.index(),
                            new HealthRequest(cattle, at.withNano(0), "Đo nhiệt", value, null, null, null, List.of(), null));
                    case "kg" -> weighIns.weighIn(farm, cattle, actor, at.withNano(0), value, spec.taskType().equals("weigh") ? null : "Cân khi làm việc");
                    default -> { }
                }
            }
            return tasks.submit(farm, task, rollUp(spec, targets.list(farm, task)), actor);
        });
    }

    /** The task's per-animal evidence: each such item is the recorded values in cow order; the rest stays as turned in. */
    static List<Submitted> rollUp(Spec spec, List<Target> list) {
        var next = new ArrayList<Submitted>();
        for (Submitted s : spec.submitted())
            if (!PER_ANIMAL.contains(spec.evidence().get(s.index()).kind())) next.add(s);
        for (int i = 0; i < spec.evidence().size(); i++) {
            if (!PER_ANIMAL.contains(spec.evidence().get(i).kind())) continue;
            int index = i;
            var values = list.stream().flatMap(t -> t.results().stream()).filter(s -> s.index() == index).map(Submitted::value).toList();
            if (!values.isEmpty()) next.add(new Submitted(index, values));
        }
        next.sort((a, b) -> a.index() - b.index());
        return next;
    }

    private static boolean perAnimal(String type) {
        return TaskTaxonomy.type(type).map(t -> t.target().equals("Con")).orElse(false);
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
