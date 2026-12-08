package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.cattle.api.CattleMovementCheck;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.EvidenceRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.PendingMove;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SpecRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Catalog;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Type;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What each work task is and what it takes to accept it. Owners set a task's type (its evidence and review level
 * follow); the assignee turns in the evidence a worker can type (numbers, ear tags, notes, a yes). Photos and
 * videos stay listed as needed and arrive with file upload.
 */
@Service
@RequiredArgsConstructor
public class AcceptanceService {
    private static final int MAX_TASKS = 50;
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;
    private final FeedChecks feedChecks;
    private final TaskTargetRepository targets;
    private final CattleMovementCheck movementCheck;

    @Transactional(readOnly = true)
    public Catalog catalog(UUID farm, String language) {
        guard.authorize(farm, false);
        return TaskTaxonomy.catalog(language);
    }

    @Transactional(readOnly = true)
    public List<Spec> specs(UUID farm, List<UUID> tasks) {
        guard.authorize(farm, false);
        if (tasks.size() > MAX_TASKS) throw new AppException(ErrorCode.INVALID_INPUT, "At most 50 taskIds");
        return repo.specs(farm, tasks, tenant.getRole() == FarmRole.FARM_OWNER ? null : tenant.getMembershipId()).stream()
                .map(s -> feedChecks.withRation(farm, s)).toList();
    }

    /** Where each task belongs (part of which work, which lot), at most 50 at a time. */
    @Transactional(readOnly = true)
    public List<AcceptanceDtos.WorkLink> links(UUID farm, List<UUID> tasks) {
        guard.authorize(farm, false);
        if (tasks.size() > MAX_TASKS) throw new AppException(ErrorCode.INVALID_INPUT, "At most 50 taskIds");
        return repo.links(farm, tasks, tenant.getRole() == FarmRole.FARM_OWNER ? null : tenant.getMembershipId());
    }

    @Transactional
    public Spec put(UUID farm, UUID task, SpecRequest r) {
        guard.lock(farm, true);
        repo.task(farm, task).orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
        repo.spec(farm, task).ifPresent(s -> {
            if (Set.of("SUBMITTED", "ACCEPTED").contains(s.review().state()))
                throw new AppException(ErrorCode.CONFLICT, "Reviewed work keeps its type");
        });
        Type type = typeOf(r.taskType());
        if (TaskTaxonomy.CASE_ONLY.contains(type.key()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Tiêu huỷ and Điều trị are given from the cow's case");
        String level = r.reviewLevel() == null ? type.reviewLevel() : r.reviewLevel();
        if (!TaskTaxonomy.LEVELS.contains(level)) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown review level");
        // Only a move names where the cows go; the barn must be the farm's and in use.
        if (r.toBarnId() != null && !type.key().equals("move"))
            throw new AppException(ErrorCode.INVALID_INPUT, "Only a move names a target barn");
        if (r.toBarnId() != null)
            movementCheck.validateMoveGroup(farm, targets.list(farm, task).stream()
                    .map(AcceptanceDtos.Target::cattleId).toList(), r.toBarnId());
        // Tiêm phòng / Tẩy giun given on their own name the drug, so the cows' withdrawal is known when they are sold.
        if (r.medicationId() != null && !MedicationDoseRepository.DOSED.contains(type.key()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Only Tiêm phòng and Tẩy giun name a drug");
        if (r.medicationId() != null && !repo.medicationInUse(farm, r.medicationId()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown or unused drug");
        List<Evidence> evidence = r.evidence() == null ? type.evidence() : r.evidence();
        for (Evidence e : evidence)
            if (!TaskTaxonomy.asked(e.kind()) || e.label() == null || e.label().isBlank() || e.label().length() > 80)
                throw new AppException(ErrorCode.INVALID_INPUT, "Evidence needs a known kind and a label");
        return feedChecks.withRation(farm, repo.put(farm, task, type.key(), level, evidence, r.toBarnId(), r.medicationId()));
    }

    /** Owner and workers: cows walked to another barn whose move waits for the owner (see PendingMove). */
    @Transactional(readOnly = true)
    public List<PendingMove> pendingMoves(UUID farm) {
        guard.authorize(farm, false);
        return repo.pendingMoves(farm);
    }

    /**
     * A move handed out for named cows (a field request approved by the owner): the target barn and the cows, so the
     * worker's hand-in shows them there at once and the owner's acceptance moves them, as any move task.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachMove(UUID farm, UUID task, UUID toBarn, List<UUID> cattle) {
        Type type = typeOf("move");
        movementCheck.validateMoveGroup(farm, cattle, toBarn);
        repo.put(farm, task, type.key(), type.reviewLevel(), type.evidence(), toBarn);
        targets.replace(farm, task, cattle);
    }

    /** Culling a case's cow (strict: the vet's record and photos); the cow leaves the farm once it is accepted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachCull(UUID farm, UUID task, UUID caseId) {
        Type type = typeOf("cull");
        repo.putCase(farm, task, type.key(), type.reviewLevel(), type.evidence(), caseId, null, null);
    }

    /** Owner or the task's assignee; each item replaces the one at its index. */
    @Transactional
    public Spec submit(UUID farm, UUID task, EvidenceRequest r) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !ref.doneBy(tenant.getMembershipId())) throw notFound();
        if (!ref.status().equals("PLANNED") && !ref.status().equals("IN_PROGRESS"))
            throw new AppException(ErrorCode.CONFLICT, "Evidence is turned in while the work is open");
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "Handed-in evidence is locked");
        var next = new ArrayList<>(spec.submitted());
        for (Submitted s : r.items()) {
            if (s.index() >= spec.evidence().size()) throw new AppException(ErrorCode.INVALID_INPUT, "No evidence item at this index");
            check(spec.evidence().get(s.index()).kind(), s.value());
            next.removeIf(o -> o.index().equals(s.index()));
            next.add(s);
        }
        next.sort((a, b) -> a.index() - b.index());
        return feedChecks.withRation(farm, repo.submit(farm, task, next, actor));
    }

    /** Caller holds the farm lock: the spec of a task just handed out from a lot's plan item (its own level and evidence, else the type's). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachPlanned(UUID farm, UUID task, String typeKey, String level, List<Evidence> evidence,
            UUID batch, LocalDate date, String slot) {
        attachPlanned(farm, task, typeKey, level, evidence, batch, date, slot, List.of());
    }

    /** A lot's plan item handed out, shared with the lot's other keepers (helpers) when it has two. */
    public void attachPlanned(UUID farm, UUID task, String typeKey, String level, List<Evidence> evidence,
            UUID batch, LocalDate date, String slot, List<UUID> helpers) {
        Type type = typeOf(typeKey);
        repo.putPlanned(farm, task, type.key(), level == null ? type.reviewLevel() : level,
                evidence == null ? type.evidence() : evidence, batch, date, slot, helpers);
    }

    /** An intake (nhập bò) the owner gave: its type, review and evidence, shared with a second person when named. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachIntake(UUID farm, UUID task, List<UUID> helpers) {
        Type type = typeOf("intake");
        repo.put(farm, task, type.key(), type.reviewLevel(), type.evidence());
        if (!helpers.isEmpty()) repo.setHelpers(farm, task, helpers);
    }

    /** The task's assignee, sharers and status, for the resources hung on a task (its intake). */
    @Transactional(propagation = Propagation.MANDATORY)
    public java.util.Optional<AcceptanceRepository.TaskRef> taskRef(UUID farm, UUID task) { return repo.task(farm, task); }

    /** The keepers a plan task is shared with, after the lot's keepers change. */
    public void shareWith(UUID farm, UUID task, List<UUID> helpers) { repo.setHelpers(farm, task, helpers); }

    /** A work task handed out from a sick cow's treatment plan: its spec names the case, the plan day and the item. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachCase(UUID farm, UUID task, String typeKey, String level, List<Evidence> evidence,
            UUID caseId, LocalDate date, String slot) {
        Type type = typeOf(typeKey);
        repo.putCase(farm, task, type.key(), level == null ? type.reviewLevel() : level,
                evidence == null ? type.evidence() : evidence, caseId, date, slot);
    }

    /** A work task walking a case's recovered cow back to a barn ("move", the ear tag as evidence). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachReturn(UUID farm, UUID task, UUID caseId, UUID barn) {
        Type type = typeOf("move");
        repo.putReturn(farm, task, type.reviewLevel(), type.evidence(), caseId, barn);
    }

    /**
     * Cân & giao bò (phiếu xuất bán): done cow by cow, each named cow its full readings (Cập nhật thông số) before it goes
     * on the truck, so the work itself asks for nothing more; the owner confirms the delivery on the ticket.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachSaleWeigh(UUID farm, UUID task) {
        repo.put(farm, task, TaskTargetService.SALE, "light", List.of());
    }

    /** A catch-up vaccine task for cows that missed their lot's dose: a vaccination, its cows named on the task. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void attachCatchUp(UUID farm, UUID task) {
        Type type = typeOf("vacc");
        repo.put(farm, task, type.key(), type.reviewLevel(), type.evidence());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void releasePlanItem(UUID farm, UUID task) { repo.releasePlanItem(farm, task); }

    /** Work called off because its lot's plan changed: the item is free and its hand-out may run again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void callOffPlanItem(UUID farm, UUID task) {
        repo.releasePlanItem(farm, task);
        repo.forgetHandOut(farm, task);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<AcceptanceRepository.PlanLink> planLinks(UUID farm, LocalDate date) { return repo.planLinks(farm, date); }

    static Type typeOf(String key) {
        return TaskTaxonomy.type(key).orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Unknown task type"));
    }

    /** A value fits its kind: kg / temp / num a number (or one per animal), tag ear tags, doc a note, ok a yes. */
    static void check(String kind, Object value) {
        boolean fits = switch (kind) {
            case "kg" -> numbers(value, 0, 20000);
            case "temp" -> numbers(value, 30, 45);
            case "num" -> numbers(value, 0, 100000);
            case "tag" -> value instanceof String s ? !s.isBlank() && s.length() <= 40
                    : value instanceof Collection<?> c && !c.isEmpty() && c.size() <= 500
                      && c.stream().allMatch(t -> t instanceof String s && !s.isBlank() && s.length() <= 40);
            case "doc" -> value instanceof String s && !s.isBlank() && s.length() <= 500;
            case "ok" -> Boolean.TRUE.equals(value);
            case "trough" -> "LEFT".equals(value) || "EMPTY".equals(value);
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "Photos and videos are sent as files");
        };
        if (!fits) throw new AppException(ErrorCode.INVALID_INPUT, "Evidence value does not fit its kind");
    }

    private static boolean numbers(Object value, double min, double max) {
        if (value instanceof Number n) return n.doubleValue() >= min && n.doubleValue() <= max;
        return value instanceof Collection<?> c && !c.isEmpty() && c.size() <= 500
                && c.stream().allMatch(v -> v instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max);
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
