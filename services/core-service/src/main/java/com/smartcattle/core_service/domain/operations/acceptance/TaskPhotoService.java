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

    @Transactional
    public Spec bind(UUID farm, UUID task, PhotoRequest r) {
        UUID actor = guard.lock(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!tenant.getMembershipId().equals(ref.assignee())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        if (r.index() >= spec.evidence().size() || !"cam".equals(spec.evidence().get(r.index()).kind()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Photos go to a photo step");
        if (!(ref.status().equals("PLANNED") || ref.status().equals("IN_PROGRESS")) || Set.of("SUBMITTED", "ACCEPTED").contains(spec.review().state()))
            throw new AppException(ErrorCode.CONFLICT, "The task does not take new photos");

        UUID set = repo.evidenceSet(farm, task, r.index(), actor);
        bindings.bind(new Caller(actor, farm, AccessChannel.TENANT), new BindingTarget(farm, Purpose.WORK_TASK_EVIDENCE, task, set), r.attachmentIds());

        // The step's value is every photo bound to it so far.
        List<Object> ids = new ArrayList<>(repo.stepPhotoIds(farm, task, r.index()));
        var next = new ArrayList<>(spec.submitted());
        next.removeIf(s -> s.index().equals(r.index()));
        next.add(new Submitted(r.index(), ids));
        next.sort((a, b) -> a.index() - b.index());
        return feedChecks.withRation(farm, repo.submit(farm, task, next, actor));
    }

    @Transactional(readOnly = true)
    public List<StepPhotos> list(UUID farm, UUID task) {
        UUID actor = guard.authorize(farm, false);
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !tenant.getMembershipId().equals(ref.assignee())) throw notFound();
        var caller = new Caller(actor, farm, AccessChannel.TENANT);
        Map<Integer, List<FileSummary>> byStep = new LinkedHashMap<>();
        for (var p : repo.boundPhotos(farm, task))
            byStep.computeIfAbsent(p.index(), i -> new ArrayList<>()).add(new FileSummary(p.id(), p.fileName(), p.mediaType(),
                    p.bytes(), State.valueOf(p.state()), AttachmentLinks.path(caller, p.id()) + "/content"));
        return byStep.entrySet().stream().map(e -> new StepPhotos(e.getKey(), e.getValue())).toList();
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
