package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.cattle.api.CattleMovementCheck;
import com.smartcattle.core_service.domain.cattle.api.CattleRelocation;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The owner's review of handed-in work. The assignee hands a started task in once every required item they can
 * type is there (evidence then locks); an automatic review accepts it at once, any other waits as SUBMITTED until the
 * owner accepts it, accepts it anyway with a reason, or returns it with a reason for a redo. An accepted task
 * completes at the time it was handed in. Photos count once bound to their step; videos are not counted yet.
 */
@Slf4j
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
    private final StockReceipts stockReceipts;
    private final TreatmentPlanService treatmentPlans;
    private final CaseReturnService caseReturns;
    private final com.smartcattle.core_service.domain.operations.healthcase.CaseCullService caseCulls;
    private final TaskTargetRepository targets;
    private final CattleRelocation relocation;
    private final CattleMovementCheck movementCheck;
    private final com.smartcattle.core_service.domain.operations.spi.AcceptedMoveEffects fieldRequests;
    private final com.smartcattle.core_service.domain.operations.intake.IntakeAcceptance intakes;
    private final ReadingReviewService readings;
    private final com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository doses;
    private final SaleRun saleRun;
    private final WorkerPointsService points;
    private final DoneTime doneTime;

    @Transactional
    public Spec handIn(UUID farm, UUID task, String note) {
        return handIn(farm, task, note, null, null);
    }

    /**
     * @param doneAt     when the worker pressed Nộp, by the phone's clock (null: now) — kept while the phone had no signal
     * @param deviceTime the phone's clock as it sent this ({@link DoneTime#DEVICE_TIME_HEADER}), for the skew
     */
    @Transactional
    public Spec handIn(UUID farm, UUID task, String note, java.time.Instant doneAt, String deviceTime) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        String state = spec.review().state();
        // A second press, or a retry after a lost answer, changes nothing.
        if (state.equals("SUBMITTED") || state.equals("ACCEPTED")) return feedChecks.withRation(farm, spec);
        if (!ref.status().equals("IN_PROGRESS")) throw new AppException(ErrorCode.CONFLICT, "Start the work before handing it in");
        // When the work was done — not when this request got through: a hand-in kept with no signal arrives later.
        var times = repo.times(farm, task);
        var received = clock.now();
        DoneTime.Done done = doneTime.resolve(doneAt, deviceTime, times.plannedStart());
        // No credible phone time: the work is taken as done the moment the server received it (one instant for both).
        if (!done.fromDevice()) done = new DoneTime.Done(received, DoneTime.SERVER, done.skewMs(), done.refused());
        // Nộp is pressed after the photos: never earlier than the last one taken.
        var lastPhoto = done.fromDevice() ? repo.lastPhotoTakenAt(farm, task) : null;
        if (lastPhoto != null && done.at().isBefore(lastPhoto))
            done = new DoneTime.Done(lastPhoto, done.source(), done.skewMs(), null);
        if (done.refused() != null)
            log.info("Device time of hand-in {} refused ({}); server time used", task, done.refused());
        // Done after its end: charged as the scan would have (it does not look at handed-in work). Done in time but only
        // heard of now: a lateness the scan wrote meanwhile is excused.
        points.settleLateness(farm, task, done.at(), times.due());
        // Work done cow by cow (Cập nhật thông số of some cows or a lot, Kiểm tra đàn): each cow its own check; a cow's
        // own readings ticket goes the readings' way.
        boolean byCow = TaskTargetService.byCow(spec) && !readings.isTicket(farm, task);
        // Readings that waited for their plain photos: their triage and the owner's alarm were set when they were sent.
        if (spec.taskType().equals(ReadingReviewService.TYPE) && !byCow)
            return feedChecks.withRation(farm, readings.handedIn(farm, task, actor, note == null || note.isBlank() ? null : note.strip(), true));
        if (byCow) {
            int[] cows = targets.progress(farm, task);
            if (cows[0] == 0) throw new AppException(ErrorCode.INVALID_INPUT, "The work lists no cow");
            if (cows[1] < cows[0]) throw new AppException(ErrorCode.INVALID_INPUT, "Every cow first");
        }
        // An intake's evidence is its cows, each recorded and scanned; other work its required items.
        if (spec.taskType().equals("intake")) intakes.requireComplete(farm, task);
        else if (missing(spec) > 0) throw new AppException(ErrorCode.INVALID_INPUT, "Required evidence is missing");
        String why = note == null || note.isBlank() ? null : note.strip();
        boolean feed = spec.taskType().equals("feed");
        if (feed && why == null && feedChecks.offRation(farm, task, spec))
            throw new AppException(ErrorCode.INVALID_INPUT, "Say why the bags poured differ from the ration");

        var at = done.at();
        repo.event(farm, task, "HAND_IN", actor, why, spec.submitted());
        // The cows were given the drug when the work was done: their withdrawal starts now, whatever the owner decides.
        if (com.smartcattle.core_service.domain.operations.health.MedicationDoseRepository.DOSED.contains(spec.taskType()))
            doses.recordHandIn(farm, task, spec.taskType(), actor, at.withNano(0));
        // The server's checks: a warning keeps the work for the owner; a failure makes it suspect.
        List<Check> checks = feed ? feedChecks.check(farm, task, spec, why)
                : spec.taskType().equals(StockReceipts.TYPE) ? stockReceipts.check(farm, task, spec) : List.of();
        // A meal fed far from its time waits for the owner instead of passing on its own.
        if (feed) {
            var timing = feedChecks.timing(farm, task, at);
            if (timing.isPresent()) {
                checks = new java.util.ArrayList<>(checks);
                checks.add(timing.get());
            }
        }
        // Cows not found when the herd was looked over, or not bathed / trimmed: the owner sees them.
        if (spec.taskType().equals(TaskTargetService.HERDCHECK) || TaskTargetService.photoByCow(spec)
                || spec.taskType().equals(TaskTargetService.SALE)) {
            var missing = targets.notFound(farm, task);
            if (!missing.isEmpty()) checks = List.of(new Check("MISSING", "WARN", "Không thấy: " + String.join(", ", missing)));
        }
        repo.checks(farm, task, checks);
        var failed = checks.stream().filter(c -> c.result().equals("FAIL")).toList();
        boolean flagged = checks.stream().anyMatch(c -> !c.result().equals("PASS"));
        // A cow's readings are each reviewed on their own: the work of some cows or a lot is done once they are in. Each
        // cow's photo of a bath or a hoof trim is the owner's to look at, as the work's review level says.
        // A sale run waits for the owner: its cows' readings are accepted with the delivery, on the ticket.
        boolean ownReviews = byCow && !TaskTargetService.photoByCow(spec)
                && !spec.taskType().equals(TaskTargetService.SALE);
        if (("auto".equals(spec.reviewLevel()) || ownReviews) && !flagged) {
            lifecycle.completeAccepted(farm, task, actor, at);
            settle(farm, task, spec, at, actor, actor);
            repo.event(farm, task, "AUTO_ACCEPT", null, null, null);
            return feedChecks.withRation(farm, repo.handIn(farm, task, actor, received, done, "ACCEPTED"));
        }
        Spec result = repo.handIn(farm, task, actor, received, done, "SUBMITTED");
        lifecycle.announce(farm, task, actor);
        if (failed.isEmpty()) notifications.handedIn(farm, task, actor);
        else notifications.suspect(farm, task, String.join(". ", failed.stream().map(Check::detail).toList()));
        return feedChecks.withRation(farm, result);
    }

    @Transactional
    public Spec review(UUID farm, UUID task, ReviewRequest r) {
        UUID actor = guard.lock(farm, true);
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (!spec.review().state().equals("SUBMITTED")) throw new AppException(ErrorCode.CONFLICT, "Only handed-in work is reviewed");
        // A sale run is accepted as its ticket's delivery (Xác nhận đã giao), or done again; a boarded cow's readings with it.
        boolean sale = spec.taskType().equals(TaskTargetService.SALE);
        if (sale && !r.decision().equals("RETURN"))
            throw new AppException(ErrorCode.CONFLICT, "A sale run is accepted by confirming its delivery");
        if (targets.boardedTicket(farm, task))
            throw new AppException(ErrorCode.CONFLICT, "This cow's readings are decided with its sale delivery");
        String note = r.note() == null ? null : r.note().strip();
        if (!r.decision().equals("ACCEPT") && (note == null || note.isEmpty()))
            throw new AppException(ErrorCode.INVALID_INPUT, "A reason is required");
        // Suspect work is passed only on purpose: anyway, with why.
        if (r.decision().equals("ACCEPT") && repo.suspect(farm, task))
            throw new AppException(ErrorCode.INVALID_INPUT, "Suspect work is accepted anyway, with a reason");

        repo.event(farm, task, r.decision(), actor, note, null);
        if (r.decision().equals("RETURN")) {
            // Readings sent back are refused for good; the worker sends them again for the same work.
            if (heldReadings(spec)) readings.returned(farm, task, actor, note);
            if (sale) saleRun.redo(farm, task, actor, note);
            Spec back = repo.decide(farm, task, "RETURNED", "RETURN", note, actor, r.redoDueAt());
            lifecycle.announce(farm, task, actor);
            notifications.returned(farm, task);
            return feedChecks.withRation(farm, back);
        }
        lifecycle.completeAccepted(farm, task, actor, spec.review().workDoneAt());
        settle(farm, task, spec, spec.review().workDoneAt(), spec.review().handedInBy(), actor);
        return feedChecks.withRation(farm, repo.decide(farm, task, "ACCEPTED", r.decision(), note, actor, null));
    }

    /** The assignee cannot do the open work: the report is kept on the spec and the owners are told. */
    @Transactional
    public Spec blocked(UUID farm, UUID task, BlockedRequest r) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (!ref.status().equals("PLANNED") && !ref.status().equals("IN_PROGRESS")
                || Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "Only open work can be reported");
        String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
        repo.event(farm, task, "BLOCKED", actor, note == null ? r.reason() : r.reason() + ": " + note, null);
        Spec result = repo.blocked(farm, task, r.reason(), note);
        lifecycle.announce(farm, task, actor);
        notifications.blocked(farm, task, actor);
        return feedChecks.withRation(farm, result);
    }

    /** Owner: the queue of one or more review states, the longest waiting first. */
    @Transactional(readOnly = true)
    public List<ReviewItem> queue(UUID farm, List<String> states) {
        return queue(farm, states, null);
    }

    /** As queue; {@code include} (a task opened from a link) comes first when it is in these states, so never cut off. */
    @Transactional(readOnly = true)
    public List<ReviewItem> queue(UUID farm, List<String> states, UUID include) {
        guard.authorize(farm, true);
        if (states.isEmpty() || !STATES.containsAll(states)) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown review state");
        return repo.queue(farm, states, include);
    }

    /** Required items still missing among those the assignee can turn in (typed values and bound photos). */
    static long missing(Spec spec) {
        return IntStream.range(0, spec.evidence().size())
                .filter(i -> !spec.evidence().get(i).optional() && !FILE_KINDS.contains(spec.evidence().get(i).kind()))
                .filter(i -> spec.submitted().stream().noneMatch(s -> s.index() == i))
                .count();
    }

    /** Work whose readings (or skin scan) wait for the owner before they are in the cow's record. */
    private static boolean heldReadings(Spec spec) {
        return spec.taskType().equals(ReadingReviewService.TYPE);
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }

    /**
     * Accepted work leaves its traces: a feeding goes into the lot's feed log at the time it was handed in (which
     * draws the store down) and its open bags stay in the barn for the next meal.
     */
    private void settle(UUID farm, UUID task, Spec spec, java.time.LocalDateTime doneAt, UUID by, UUID owner) {
        if (spec.taskType().equals("feed")) feedChecks.settle(farm, task, spec, doneAt, by);
        // A move counts once accepted: a case's cow walked back, else the task's named cows, at the time the work was done.
        if (spec.taskType().equals("move") && !caseReturns.accepted(farm, task, doneAt, by) && spec.toBarnId() != null) {
            var cows = targets.list(farm, task).stream().map(AcceptanceDtos.Target::cattleId).toList();
            movementCheck.validateMoveGroup(farm, cows, spec.toBarnId());
            for (UUID cow : cows)
                relocation.relocate(farm, cow, spec.toBarnId(), by, doneAt, "Theo việc được duyệt");
        }
        if (spec.taskType().equals("move")) fieldRequests.moveAccepted(farm, task, doneAt, owner);
        if (spec.taskType().equals("cull")) caseCulls.accepted(farm, task, doneAt, owner);
        if (spec.taskType().equals("intake")) intakes.accepted(farm, task, owner);
        // Goods received: the counted quantity into the store at the ordered price.
        if (spec.taskType().equals(StockReceipts.TYPE)) stockReceipts.accepted(farm, task, spec, doneAt, owner);
        // Readings held for review enter the cow's record, as the worker's.
        if (heldReadings(spec)) readings.accepted(farm, task, by);
        // Self-reported "Việc khác" accepted by the owner awards +1 point (capped at 3/worker/day).
        if ("other".equals(spec.taskType()) && repo.isSelfReport(farm, task)) {
            UUID assignee = repo.task(farm, task).map(AcceptanceRepository.TaskRef::assignee).orElse(null);
            var cows = targets.list(farm, task);
            UUID cattleId = cows.size() == 1 ? cows.getFirst().cattleId() : null;
            points.awardOtherWork(farm, assignee, task, cattleId, (doneAt != null ? doneAt : clock.now()).toLocalDate());
        }
        treatmentPlans.accepted(farm, task, spec, doneAt);
    }
}
