package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentPurposeHandler;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

/**
 * Who may upload, bind and read the pages of an intake's purchase papers (LOT_DOCUMENT; the parent is the intake's work
 * task). Uploading and binding: the people doing the intake, while it is started and not handed in. Reading: they and
 * the farm's owners. Anyone else sees nothing.
 */
@Component
@RequiredArgsConstructor
public class LotDocumentHandler implements AttachmentPurposeHandler {
    private final LotDocumentRepository repo;

    @Override public Purpose purpose() { return Purpose.LOT_DOCUMENT; }

    @Override public UUID farm(UUID task) {
        return repo.intakeFarm(task).orElseThrow(OperationsNotFoundException::new);
    }

    @Override public void authorizeParent(Caller caller, Scope scope, boolean write) {
        if (caller.channel() != AccessChannel.TENANT || !scope.farmId().equals(caller.farmId())) throw new OperationsNotFoundException();
        var work = repo.work(scope.farmId(), scope.parentId()).orElseThrow(OperationsNotFoundException::new);
        boolean doer = work.doers().contains(caller.userId());
        if (write) {
            if (!doer) throw new OperationsNotFoundException();
            available(work.status().equals("IN_PROGRESS") && !work.review().equals("SUBMITTED") && !work.review().equals("ACCEPTED"),
                    "The intake does not take new papers");
        } else if (!doer && !repo.owner(scope.farmId(), caller.userId())) throw new OperationsNotFoundException();
    }

    /** A set of pages (the target) goes to a paper of the intake still kept, by one doing it while it is open. */
    @Override public void authorizeBinding(Caller caller, BindingTarget target) {
        authorizeParent(caller, new Scope(target.farmId(), caller.userId(), Purpose.LOT_DOCUMENT, target.parentId(), null), true);
        repo.setDocument(target.farmId(), target.parentId(), target.resourceId()).orElseThrow(OperationsNotFoundException::new);
    }

    @Override public List<UUID> boundIds(BindingTarget target) {
        return repo.boundIds(target.farmId(), target.parentId(), target.resourceId());
    }

    @Override public void link(Caller caller, BindingTarget target, List<UUID> ids) {
        authorizeBinding(caller, target);
        repo.link(target.farmId(), target.parentId(), target.resourceId(), ids);
    }

    @Override public void authorizeBound(Caller caller, Scope scope, UUID attachment) {
        authorizeParent(caller, scope, false);
        if (!repo.pageOfTask(scope.farmId(), scope.parentId(), attachment)) throw new OperationsNotFoundException();
    }
}
