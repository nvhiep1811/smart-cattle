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
 * Who may upload, bind and read the pages of purchase/sale papers (LOT_DOCUMENT for worker task uploads;
 * LOT_DOCUMENT_CREATE draft uploads for owners attaching during self-intake, assigned intake, or directly on a lot).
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

    /**
     * When parentId is non-null: worker binding task-scoped LOT_DOCUMENT pages.
     * When parentId is null: owner binding LOT_DOCUMENT_CREATE draft pages into a kept paper set.
     */
    @Override public void authorizeBinding(Caller caller, BindingTarget target) {
        if (target.parentId() == null) {
            if (caller.channel() != AccessChannel.TENANT || !target.farmId().equals(caller.farmId())
                    || !repo.owner(target.farmId(), caller.userId())) {
                throw new OperationsNotFoundException();
            }
            repo.setDocumentForDraft(target.farmId(), target.resourceId()).orElseThrow(OperationsNotFoundException::new);
            return;
        }
        authorizeParent(caller, new Scope(target.farmId(), caller.userId(), Purpose.LOT_DOCUMENT, target.parentId(), null), true);
        repo.setDocument(target.farmId(), target.parentId(), target.resourceId()).orElseThrow(OperationsNotFoundException::new);
    }

    @Override public List<UUID> boundIds(BindingTarget target) {
        return target.parentId() == null ? List.of() : repo.boundIds(target.farmId(), target.parentId(), target.resourceId());
    }

    @Override public void link(Caller caller, BindingTarget target, List<UUID> ids) {
        authorizeBinding(caller, target);
        if (target.parentId() == null) {
            repo.linkDraft(target.farmId(), target.resourceId(), ids);
        } else {
            repo.link(target.farmId(), target.parentId(), target.resourceId(), ids);
        }
    }

    @Override public void authorizeBound(Caller caller, Scope scope, UUID attachment) {
        if (caller.channel() != AccessChannel.TENANT || !scope.farmId().equals(caller.farmId())) {
            throw new OperationsNotFoundException();
        }
        if (scope.parentId() != null) {
            authorizeParent(caller, scope, false);
            if (!repo.pageOfTask(scope.farmId(), scope.parentId(), attachment)) throw new OperationsNotFoundException();
            return;
        }
        var page = repo.pageScope(scope.farmId(), attachment).orElseThrow(OperationsNotFoundException::new);
        if (repo.owner(scope.farmId(), caller.userId())) return;
        if (page.taskId() != null) {
            var work = repo.work(scope.farmId(), page.taskId()).orElse(null);
            if (work != null && work.doers().contains(caller.userId())) return;
        }
        throw new OperationsNotFoundException();
    }
}
