package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.cattle.api.CattleMovementCheck;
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
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.time.LocalDateTime;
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
 * Work done animal by animal: the cows a task covers and one result per cow. Cập nhật thông số (of some cows or a lot)
 * and Kiểm tra đàn: each cow Ổn (a herd check), its own readings ticket (ReadingsRequest.forTaskId), or skipped with
 * why; the work is done once every cow is. Other work (a sale weighing, a vaccination): values per cow, a weight going
 * into the cow's growth record; the task's evidence becomes the values in cow order, so it is handed in as usual.
 */
@Service
@RequiredArgsConstructor
public class TaskTargetService {
    /** Kinds recorded one value per animal. */
    static final Set<String> PER_ANIMAL = Set.of("kg", "num");
    public static final String HERDCHECK = "herdcheck";
    /** Work done cow by cow, each cow photographed once (Tắm, Cắt móng): the photo marks the cow done. */
    public static final Set<String> PHOTO_BY_COW = Set.of("bath", "hoof");
    /** A sale ticket's Cân & giao bò: each cow its full readings; a cow whose readings are fine goes on the truck. */
    public static final String SALE = "sell";
    /** Work done cow by cow, each cow a check of its own: Cập nhật thông số of some cows or a lot, Kiểm tra đàn, the
     * work each cow is photographed for, and a sale run. */
    public static final Set<String> BY_COW = Set.of(ReadingReviewService.TYPE, HERDCHECK, "bath", "hoof", SALE);
    private static final Set<String> OPEN = Set.of("OPEN", "RETURNED");
    public static final String VACC = "vacc";

    /**
     * Work each cow is photographed for: Tắm, Cắt móng, and Tiêm phòng as the catalogue gives it — the vial's label
     * (its first photo step), then each cow's photos (its last). A vaccination with evidence of its own (an owner's, or
     * one from before with ear tags typed) has at most one photo step and stays step by step.
     */
    public static boolean photoByCow(Spec spec) {
        return PHOTO_BY_COW.contains(spec.taskType())
                || (VACC.equals(spec.taskType()) && spec.evidence().stream().filter(e -> "cam".equals(e.kind())).count() >= 2);
    }

    /** Work done cow by cow, each cow a check of its own (BY_COW), or photographed (photoByCow). */
    public static boolean byCow(Spec spec) { return BY_COW.contains(spec.taskType()) || photoByCow(spec); }
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository tasks;
    private final TaskTargetRepository targets;
    private final CattleMovementCheck movementCheck;
    private final CattleWeighIns weighIns;
    private final OperationsClock clock;

    /**
     * Owner or assignee. Work from a lot's plan or a case lists its cows the first time it is read; a lot's work not
     * handed in yet keeps following the lot (Cả lô): cows that came in are added, cows that left go unless recorded.
     */
    @Transactional
    public List<Target> list(UUID farm, UUID task) {
        guard.lock(farm, false);
        var ref = tasks.task(farm, task).orElseThrow(this::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !ref.doneBy(tenant.getMembershipId())) throw notFound();
        var found = targets.list(farm, task);
        var spec = tasks.spec(farm, task);
        if (spec.isEmpty() || !perAnimal(spec.get().taskType()) && !photoByCow(spec.get())) return found;
        if (!found.isEmpty()) {
            boolean open = List.of("PLANNED", "IN_PROGRESS").contains(ref.status()) && OPEN.contains(spec.get().review().state());
            if (!open || !targets.ofLot(farm, task)) return found;
            targets.follow(farm, task, targets.scopeCattle(farm, task));
            return targets.list(farm, task);
        }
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
        // Work for a lot or some cows (a vaccination, a sale weighing) may name its cows too, and so may other work a
        // worker did for one cow ("Việc khác" from its profile), so it lands in that cow's record.
        if (!perAnimal(spec.taskType()) && !spec.taskType().equals("other")
                && !TaskTaxonomy.type(spec.taskType()).map(t -> t.target().toLowerCase().contains("con")).orElse(false))
            throw new AppException(ErrorCode.INVALID_INPUT, "This work is not done animal by animal");
        if (new HashSet<>(cattle).size() != cattle.size()) throw new AppException(ErrorCode.INVALID_INPUT, "A cow is listed twice");
        if (targets.activeCount(farm, cattle) != cattle.size())
            throw new AppException(ErrorCode.INVALID_INPUT, "Every cow must be active in this farm");
        if (targets.anyDone(farm, task)) throw new AppException(ErrorCode.CONFLICT, "Cows already recorded keep the list");
        if ("move".equals(spec.taskType()) && spec.toBarnId() != null)
            movementCheck.validateMoveGroup(farm, cattle, spec.toBarnId());
        targets.replace(farm, task, cattle);
    }

    /** The assignee records one cow, once, while the work is under way. */
    @Transactional
    public Spec record(UUID farm, String key, UUID task, UUID cattle, TargetRecord r) {
        return guard.execute(farm, false, "POST", "/work-tasks/" + task + "/targets/" + cattle, key, r, Spec.class, () -> {
            UUID actor = guard.authorize(farm, false);
            var ref = tasks.task(farm, task).orElseThrow(this::notFound);
            if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
            Spec spec = tasks.spec(farm, task).orElseThrow(this::notFound);
            boolean done = targets.lockDone(farm, task, cattle).orElseThrow(this::notFound);
            if (!ref.status().equals("IN_PROGRESS") || !OPEN.contains(spec.review().state()))
                throw new AppException(ErrorCode.CONFLICT, "Cows are recorded while the work is under way");
            if (done) throw new AppException(ErrorCode.CONFLICT, "This cow is recorded already");
            var at = clock.now();
            if (byCow(spec)) {
                // Ổn (a herd check only) or skipped, with why; a cow showing signs gets its readings instead.
                String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
                boolean ok = Boolean.TRUE.equals(r.ok());
                if (r.items() != null && !r.items().isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT, "A cow's readings go with its Cập nhật thông số");
                if (ok == (r.skipped() != null)) throw new AppException(ErrorCode.INVALID_INPUT, "Say the cow is fine or why it was skipped");
                if (ok && photoByCow(spec))
                    throw new AppException(ErrorCode.INVALID_INPUT, "Each cow is done with its photo");
                if (ok && !spec.taskType().equals(HERDCHECK)) throw new AppException(ErrorCode.INVALID_INPUT, "Each cow gets its Cập nhật thông số");
                if (r.skipped() != null && note == null) throw new AppException(ErrorCode.INVALID_INPUT, "Say why the cow was skipped");
                targets.mark(farm, task, cattle, ok, r.skipped(), ok ? null : note, actor, at.withNano(0));
                return tasks.spec(farm, task).orElseThrow(this::notFound);
            }
            List<Submitted> items = r.items() == null ? List.of() : r.items();
            if (items.isEmpty() == (r.skipped() == null))
                throw new AppException(ErrorCode.INVALID_INPUT, "Give the cow's values or why it was skipped");
            for (Submitted s : items) {
                if (s.index() >= spec.evidence().size() || !PER_ANIMAL.contains(spec.evidence().get(s.index()).kind()))
                    throw new AppException(ErrorCode.INVALID_INPUT, "No per-animal evidence at this index");
                if (!(s.value() instanceof Number)) throw new AppException(ErrorCode.INVALID_INPUT, "One value per cow");
                AcceptanceService.check(spec.evidence().get(s.index()).kind(), s.value());
            }
            targets.record(farm, task, cattle, items, r.skipped(), actor, at);
            for (Submitted s : items) {
                var value = new BigDecimal(s.value().toString());
                if (spec.evidence().get(s.index()).kind().equals("kg"))
                    weighIns.weighIn(farm, cattle, actor, at.withNano(0), value, "Cân khi làm việc");
            }
            return tasks.submit(farm, task, rollUp(spec, targets.list(farm, task)), actor);
        });
    }

    /**
     * The work a cow's Cập nhật thông số is part of (forTaskId): Cập nhật thông số of some cows or a lot, or Kiểm tra đàn
     * for a cow showing signs. The caller does it, it is under way, and the cow is on it, not done yet.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOpenFor(UUID farm, UUID task, UUID cattle) {
        var ref = tasks.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = tasks.spec(farm, task).orElseThrow(this::notFound);
        if (!byCow(spec)) throw new AppException(ErrorCode.INVALID_INPUT, "This work is not done cow by cow");
        if (!ref.status().equals("IN_PROGRESS") || !OPEN.contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "Cows are recorded while the work is under way");
        if (targets.lockDone(farm, task, cattle).orElseThrow(this::notFound))
            throw new AppException(ErrorCode.CONFLICT, "This cow is recorded already");
    }

    /** The cow's Cập nhật thông số (its ticket, handed in) is its row of the work. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void linkReadings(UUID farm, UUID task, UUID cattle, UUID readings, UUID actor, LocalDateTime at) {
        targets.linkReadings(farm, task, cattle, readings, actor, at);
    }

    /**
     * A sale run: the cow's readings ticket showed nothing wrong, so the cow went on the truck now (its time of sale).
     * Other work, and readings with any sign, leave the row as it is (a cow showing signs is held back).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void board(UUID farm, UUID task, UUID cattle, UUID readings, LocalDateTime at) {
        targets.board(farm, task, cattle, readings, at);
    }

    /** A boarded cow's readings ticket: reviewed with the sale delivery, never on its own. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean boardedTicket(UUID farm, UUID readings) {
        return targets.boardedTicket(farm, readings);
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
        // The cows on the list are named already: an ear-tag item nobody typed is the tags of the cows given their value.
        var tags = list.stream().filter(t -> !t.results().isEmpty()).map(Target::code).toList();
        for (int i = 0; i < spec.evidence().size(); i++) {
            int index = i;
            if (!tags.isEmpty() && "tag".equals(spec.evidence().get(i).kind()) && next.stream().noneMatch(s -> s.index() == index))
                next.add(new Submitted(index, tags));
        }
        next.sort((a, b) -> a.index() - b.index());
        return next;
    }

    private static boolean perAnimal(String type) {
        return BY_COW.contains(type) || TaskTaxonomy.type(type).map(t -> t.target().equals("Con")).orElse(false);
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
