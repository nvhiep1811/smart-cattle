package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.BlockedRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewItem;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.healthcase.CaseReturnService;
import com.smartcattle.core_service.domain.operations.healthcase.TreatmentPlanService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The owner's review of handed-in work. The assignee hands a started task in once every required item they can
 * type is there (evidence then locks); an automatic review accepts it at once, any other waits as SUBMITTED until the
 * owner accepts it, accepts it anyway with a reason, or returns it with a reason for a redo. An accepted task
 * completes at the time it was handed in. Photos count once bound to their step; videos are not counted yet.
 */
@Service
@RequiredArgsConstructor
public class TaskReviewService {
    /** Videos cannot be recorded yet; photos count once bound (POST /work-tasks/{id}/evidence-files). */
    static final Set<String> FILE_KINDS = Set.of("vid");
    private static final Set<String> STATES = Set.of("SUBMITTED", "RETURNED", "ACCEPTED");
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;
    private final OperationsClock clock;
    private final WorkTaskLifecycleService lifecycle;
    private final WorkReviewNotifications notifications;
    private final FeedChecks feedChecks;
    private final TreatmentPlanService treatmentPlans;
    private final CaseReturnService caseReturns;

    @Transactional
    public Spec handIn(UUID farm, UUID task, String note) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!tenant.getMembershipId().equals(ref.assignee())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        String state = spec.review().state();
        // A second press, or a retry after a lost answer, changes nothing.
        if (state.equals("SUBMITTED") || state.equals("ACCEPTED")) return feedChecks.withRation(farm, spec);
        if (!ref.status().equals("IN_PROGRESS")) throw new AppException(ErrorCode.CONFLICT, "Start the work before handing it in");
        if (missing(spec) > 0) throw new AppException(ErrorCode.INVALID_INPUT, "Required evidence is missing");
        String why = note == null || note.isBlank() ? null : note.strip();
        boolean feed = spec.taskType().equals("feed");
        if (feed && why == null && feedChecks.offRation(farm, task, spec))
            throw new AppException(ErrorCode.INVALID_INPUT, "Say why the bags poured differ from the ration");

        var at = clock.now();
        repo.event(farm, task, "HAND_IN", actor, why, spec.submitted());
        // The server's checks: a warning keeps the work for the owner; a failure makes it suspect.
        List<Check> checks = feed ? feedChecks.check(farm, task, spec, why) : List.of();
        repo.checks(farm, task, checks);
        var failed = checks.stream().filter(c -> c.result().equals("FAIL")).toList();
        boolean flagged = checks.stream().anyMatch(c -> !c.result().equals("PASS"));
        if ("auto".equals(spec.reviewLevel()) && !flagged) {
            lifecycle.completeAccepted(farm, task, actor, at);
            settle(farm, task, spec, at, actor);
            repo.event(farm, task, "AUTO_ACCEPT", null, null, null);
            return feedChecks.withRation(farm, repo.handIn(farm, task, actor, at, "ACCEPTED"));
        }
        Spec result = repo.handIn(farm, task, actor, at, "SUBMITTED");
        if (failed.isEmpty()) notifications.handedIn(farm, task, actor);
        else notifications.suspect(farm, task, String.join(". ", failed.stream().map(Check::detail).toList()));
        return feedChecks.withRation(farm, result);
    }

    @Transactional
    public Spec review(UUID farm, UUID task, ReviewRequest r) {
        UUID actor = guard.lock(farm, true);
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (!spec.review().state().equals("SUBMITTED")) throw new AppException(ErrorCode.CONFLICT, "Only handed-in work is reviewed");
        String note = r.note() == null ? null : r.note().strip();
        if (!r.decision().equals("ACCEPT") && (note == null || note.isEmpty()))
            throw new AppException(ErrorCode.INVALID_INPUT, "A reason is required");
        // Suspect work is passed only on purpose: anyway, with why.
        if (r.decision().equals("ACCEPT") && repo.suspect(farm, task))
            throw new AppException(ErrorCode.INVALID_INPUT, "Suspect work is accepted anyway, with a reason");

        repo.event(farm, task, r.decision(), actor, note, null);
        if (r.decision().equals("RETURN")) {
            Spec back = repo.decide(farm, task, "RETURNED", "RETURN", note, actor, r.redoDueAt());
            notifications.returned(farm, task);
            return feedChecks.withRation(farm, back);
        }
        lifecycle.completeAccepted(farm, task, actor, spec.review().handedInAt());
        settle(farm, task, spec, spec.review().handedInAt(), spec.review().handedInBy());
        return feedChecks.withRation(farm, repo.decide(farm, task, "ACCEPTED", r.decision(), note, actor, null));
    }

    /** The assignee cannot do the open work: the report is kept on the spec and the owners are told. */
    @Transactional
    public Spec blocked(UUID farm, UUID task, BlockedRequest r) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!tenant.getMembershipId().equals(ref.assignee())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (!ref.status().equals("PLANNED") && !ref.status().equals("IN_PROGRESS")
                || Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "Only open work can be reported");
        String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
        repo.event(farm, task, "BLOCKED", actor, note == null ? r.reason() : r.reason() + ": " + note, null);
        Spec result = repo.blocked(farm, task, r.reason(), note);
        notifications.blocked(farm, task, actor);
        return feedChecks.withRation(farm, result);
    }

    /** Owner: the queue of one or more review states, the longest waiting first. */
    @Transactional(readOnly = true)
    public List<ReviewItem> queue(UUID farm, List<String> states) {
        guard.authorize(farm, true);
        if (states.isEmpty() || !STATES.containsAll(states)) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown review state");
        return repo.queue(farm, states);
    }

    /** Required items still missing among those the assignee can turn in (typed values and bound photos). */
    static long missing(Spec spec) {
        return IntStream.range(0, spec.evidence().size())
                .filter(i -> !spec.evidence().get(i).optional() && !FILE_KINDS.contains(spec.evidence().get(i).kind()))
                .filter(i -> spec.submitted().stream().noneMatch(s -> s.index() == i))
                .count();
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }

    /**
     * Accepted work leaves its traces: a feeding goes into the lot's feed log at the time it was handed in (which
     * draws the store down) and its open bags stay in the barn for the next meal.
     */
    private void settle(UUID farm, UUID task, Spec spec, java.time.LocalDateTime handedInAt, UUID by) {
        if (spec.taskType().equals("feed")) feedChecks.settle(farm, task, spec, handedInAt);
        if (spec.taskType().equals("move")) caseReturns.accepted(farm, task, handedInAt, by);
        treatmentPlans.accepted(farm, task, spec, handedInAt);
    }
}
