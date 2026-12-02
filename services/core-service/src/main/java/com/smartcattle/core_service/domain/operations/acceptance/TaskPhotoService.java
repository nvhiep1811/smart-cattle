package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.CowPhotoRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.PhotoRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.StepPhotos;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Photos of a task's photo steps. The assignee binds scanned (READY) photos of their open task to one photo step; the
 * step then counts as turned in, its value the bound photo ids. The owner and the assignee list them with their
 * download paths (the attachment module checks access again on download).
 */
@Service
@RequiredArgsConstructor
public class TaskPhotoService {
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;
    private final FeedChecks feedChecks;
    private final AttachmentBindings bindings;
    private final TaskTargetRepository targets;
    private final com.smartcattle.core_service.domain.operations.shared.OperationsClock clock;
    private final DoneTime doneTime;

    @Transactional
    public Spec bind(UUID farm, UUID task, PhotoRequest r) {
        return bind(farm, task, r, null);
    }

    /** As bind, with the phone's clock as it sent ({@link DoneTime#DEVICE_TIME_HEADER}) to correct r.takenAt. */
    @Transactional
    public Spec bind(UUID farm, UUID task, PhotoRequest r, String deviceTime) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (r.index() >= spec.evidence().size() || !"cam".equals(spec.evidence().get(r.index()).kind()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Photos go to a photo step");
        if (!(ref.status().equals("PLANNED") || ref.status().equals("IN_PROGRESS")) || Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "The task does not take new photos");

        // Readings: the cow's skin set goes with the readings themselves (side photos and close-ups, V200).
        if (spec.taskType().equals(ReadingReviewService.TYPE) && r.index() == 0)
            throw new AppException(ErrorCode.INVALID_INPUT, "A readings' skin photos go with the readings");
        UUID set = repo.evidenceSet(farm, task, r.index(), actor);
        var takenAt = doneTime.corrected(r.takenAt(), deviceTime);
        if (takenAt != null) repo.evidenceTakenAt(farm, set, takenAt);
        bindings.bind(new Caller(actor, farm, AccessChannel.TENANT), new BindingTarget(farm, Purpose.WORK_TASK_EVIDENCE, task, set), r.attachmentIds());

        // The step's value is every photo bound to it so far.
        List<Object> ids = new ArrayList<>(repo.stepPhotoIds(farm, task, r.index()));
        var next = new ArrayList<>(spec.submitted());
        next.removeIf(s -> s.index().equals(r.index()));
        next.add(new Submitted(r.index(), ids));
        next.sort((a, b) -> a.index() - b.index());
        return feedChecks.withRation(farm, repo.submit(farm, task, next, actor));
    }

    /**
     * The assignee photographs one cow of work each cow is photographed for (Tắm, Cắt móng, Tiêm phòng): its photos (one
     * or more, sent together) go to the
     * task's photo step as that cow's, and the cow is done; more may follow while the work is open (never on a cow skipped).
     */
    @Transactional
    public Spec cow(UUID farm, String key, UUID task, UUID cattle, CowPhotoRequest r) {
        return guard.execute(farm, false, "POST", "/work-tasks/" + task + "/targets/" + cattle + "/photos", key, r, Spec.class, () -> {
            UUID actor = guard.authorize(farm, false);
            var ref = repo.task(farm, task).orElseThrow(this::notFound);
            if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
            Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
            if (!TaskTargetService.photoByCow(spec))
                throw new AppException(ErrorCode.INVALID_INPUT, "This work is not photographed cow by cow");
            boolean done = targets.lockDone(farm, task, cattle).orElseThrow(this::notFound);
            if (!ref.status().equals("IN_PROGRESS") || !Set.of("OPEN", "RETURNED").contains(spec.review().state()))
                throw new AppException(ErrorCode.CONFLICT, "Cows are recorded while the work is under way");
            // A cow photographed already takes more (looked back over, one taken again); a cow skipped takes none.
            if (done && targets.skipped(farm, task, cattle)) throw new AppException(ErrorCode.CONFLICT, "This cow is recorded already");
            // The cows' photo step is the work's last photo step (a vaccination's first one is the vial's label).
            int index = -1;
            for (int i = 0; i < spec.evidence().size(); i++) if ("cam".equals(spec.evidence().get(i).kind())) index = i;
            if (index < 0) throw new AppException(ErrorCode.INVALID_INPUT, "This work has no photo step");
            UUID set = repo.cowEvidenceSet(farm, task, index, actor, cattle);
            bindings.bind(new Caller(actor, farm, AccessChannel.TENANT), new BindingTarget(farm, Purpose.WORK_TASK_EVIDENCE, task, set), r.attachmentIds());
            if (!done) targets.mark(farm, task, cattle, true, null, null, actor, clock.now().withNano(0));
            List<Object> ids = new ArrayList<>(repo.stepPhotoIds(farm, task, index));
            var next = new ArrayList<>(spec.submitted());
            int step = index;
            next.removeIf(s -> s.index() == step);
            next.add(new Submitted(index, ids));
            next.sort((a, b) -> a.index() - b.index());
            return repo.submit(farm, task, next, actor);
        });
    }

    /**
     * The assignee takes a photo off its step while the work is open (taken by mistake, to take again): the step keeps
     * its other photos (none left, it is not done), the file is let go, and a cow's photo puts the cow back to do.
     */
    @Transactional
    public Spec unbind(UUID farm, UUID task, UUID attachment) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        var photo = repo.boundPhoto(farm, task, attachment).orElseThrow(this::notFound);
        if (!(ref.status().equals("PLANNED") || ref.status().equals("IN_PROGRESS")) || Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "The task's photos are handed in");
        // The step's link goes first (it holds the binding), then the file is let go, then the set once empty.
        repo.unlinkPhoto(farm, task, photo.set(), attachment);
        bindings.release(new Caller(actor, farm, AccessChannel.TENANT),
                new BindingTarget(farm, Purpose.WORK_TASK_EVIDENCE, task, photo.set()), List.of(attachment));
        repo.dropEmptySet(farm, photo.set());
        // A cow is back to do once its last photo is off; with others left it stays done.
        if (photo.cattle() != null && repo.cowPhotoCount(farm, task, photo.index(), photo.cattle()) == 0) targets.mark(farm, task, photo.cattle(), false, null, null, null, null);
        List<Object> ids = new ArrayList<>(repo.stepPhotoIds(farm, task, photo.index()));
        var next = new ArrayList<>(spec.submitted());
        next.removeIf(x -> x.index() == photo.index());
        if (!ids.isEmpty()) next.add(new Submitted(photo.index(), ids));
        next.sort((a, b) -> a.index() - b.index());
        return feedChecks.withRation(farm, repo.submit(farm, task, next, actor));
    }

    @Transactional(readOnly = true)
    public List<StepPhotos> list(UUID farm, UUID task) {
        UUID actor = guard.authorize(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !ref.doneBy(tenant.getMembershipId())) throw notFound();
        var caller = new Caller(actor, farm, AccessChannel.TENANT);
        Map<Integer, List<FileSummary>> byStep = new LinkedHashMap<>();
        Map<Integer, Map<UUID, String>> cows = new LinkedHashMap<>();
        for (var p : repo.boundPhotos(farm, task)) {
            byStep.computeIfAbsent(p.index(), i -> new ArrayList<>()).add(new FileSummary(p.id(), p.fileName(), p.mediaType(),
                    p.bytes(), State.valueOf(p.state()), AttachmentLinks.path(caller, p.id()) + "/content"));
            if (p.cow() != null) cows.computeIfAbsent(p.index(), i -> new LinkedHashMap<>()).put(p.id(), p.cow());
        }
        return byStep.entrySet().stream()
                .map(e -> new StepPhotos(e.getKey(), e.getValue(), cows.getOrDefault(e.getKey(), Map.of()))).toList();
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
