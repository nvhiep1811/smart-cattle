package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Readings;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Target;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A sale ticket's Cân & giao bò, as the sales side sees it: each cow of the run with its outcome, and the run accepted as
 * part of the delivery. A cow whose full readings showed nothing went on the truck (BOARDED, at that time); a cow showing
 * signs was held back (HELD, its readings going the usual way); a cow kept back with why (KEPT) or not found (NOT_FOUND);
 * one not done yet (LEFT). The readings of boarded cows are decided with the delivery only.
 */
@Component
@RequiredArgsConstructor
public class SaleRun {
    public static final String REDO = "Làm lại cân & giao bò";
    private final AcceptanceRepository repo;
    private final TaskTargetRepository targets;
    private final ReadingReviewService readings;
    private final WorkTaskLifecycleService lifecycle;

    /** One cow of the run. */
    public record Cow(UUID cattleId, String code, int position, String outcome, LocalDateTime doneAt, LocalDateTime boardedAt,
            String note, UUID readingsTaskId) {}

    /** The run: its work, its review and lateness, and its cows in order. */
    public record Run(UUID taskId, String status, String reviewState, LocalDateTime handedInAt, String lateExcuseReason,
            List<Cow> cows) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Run> of(UUID farm, UUID task) {
        var ref = repo.task(farm, task);
        var spec = repo.spec(farm, task);
        if (ref.isEmpty() || spec.isEmpty() || !TaskTargetService.SALE.equals(spec.get().taskType())) return Optional.empty();
        var review = spec.get().review();
        return Optional.of(new Run(task, ref.get().status(), review.state(), review.handedInAt(), review.lateExcuseReason(),
                targets.list(farm, task).stream().map(SaleRun::cow).toList()));
    }

    /** A cow's full readings as the owner reviews them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Readings readings(UUID farm, UUID ticket) {
        return readings.of(farm, ticket);
    }

    /**
     * The delivery accepts the run: each boarded cow's readings enter its record as the worker's, at the time measured
     * (+1 each), then the run itself completes at the time it was handed in. The caller holds the farm lock as owner.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void accept(UUID farm, UUID task, UUID owner, String note) {
        var spec = repo.spec(farm, task).filter(s -> TaskTargetService.SALE.equals(s.taskType())).orElseThrow(this::notFound);
        if (!spec.review().state().equals("SUBMITTED")) throw new AppException(ErrorCode.CONFLICT, "The weighing is not handed in");
        for (Target cow : targets.list(farm, task)) {
            if (cow.boardedAt() == null) continue;
            var ticket = repo.spec(farm, cow.readingsTaskId()).orElseThrow(this::notFound);
            if (!ticket.review().state().equals("SUBMITTED"))
                throw new AppException(ErrorCode.CONFLICT, "A cow's readings were decided already: " + cow.code());
            repo.event(farm, cow.readingsTaskId(), "ACCEPT", owner, note, null);
            lifecycle.completeAccepted(farm, cow.readingsTaskId(), owner, ticket.review().workDoneAt());
            readings.accepted(farm, cow.readingsTaskId(), ticket.review().handedInBy());
            repo.decide(farm, cow.readingsTaskId(), "ACCEPTED", "ACCEPT", note, owner, null);
        }
        repo.event(farm, task, "ACCEPT", owner, note, null);
        lifecycle.completeAccepted(farm, task, owner, spec.review().workDoneAt());
        repo.decide(farm, task, "ACCEPTED", "ACCEPT", note, owner, null);
    }

    /**
     * Làm lại: the cows on the truck and those skipped are done again; their readings are refused (never in the record)
     * and their tickets void. Cows held back for signs keep their readings, which go their own way.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void redo(UUID farm, UUID task, UUID owner, String note) {
        for (UUID ticket : targets.reopenForRedo(farm, task)) {
            readings.returned(farm, ticket, owner, note);
            repo.event(farm, ticket, "RETURN", owner, note, null);
            lifecycle.cancelVoided(farm, ticket, owner, REDO);
        }
    }

    /**
     * The ticket ended (cancelled, closed, or its cows sold another way): its run not decided yet is called off, saying
     * why, even when handed in. Cows already on the truck were not sold, so their readings leave the delivery and go
     * the usual way (owner's review); nothing measured is lost. Cancelled work is never charged late.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void callOff(UUID farm, UUID task, UUID owner, String reason) {
        var ref = repo.task(farm, task).orElse(null);
        if (ref == null || !(ref.status().equals("PLANNED") || ref.status().equals("IN_PROGRESS"))) return;
        targets.unboard(farm, task);
        lifecycle.cancelVoided(farm, task, owner, reason);
    }

    /** A cow sold another way leaves the run, unless it is already done on it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void drop(UUID farm, UUID task, UUID cattle) {
        targets.dropUndone(farm, task, cattle);
    }

    private static Cow cow(Target t) {
        String outcome = t.doneAt() == null ? "LEFT" : t.boardedAt() != null ? "BOARDED" : t.readingsTaskId() != null ? "HELD"
                : "NOT_FOUND".equals(t.skipped()) ? "NOT_FOUND" : "KEPT";
        return new Cow(t.cattleId(), t.code(), t.position(), outcome, t.doneAt(), t.boardedAt(), t.note(), t.readingsTaskId());
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
