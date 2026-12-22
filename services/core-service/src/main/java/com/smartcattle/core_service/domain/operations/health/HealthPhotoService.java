package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Photos of a health report: the reporter binds scanned (READY) photos to their report after sending it; the owner and
 * the reporter list them with download paths (the attachment module checks access again on download).
 */
@Service
@RequiredArgsConstructor
public class HealthPhotoService {
    private final FarmCommandGuard guard;
    private final AttachmentBindings bindings;
    private final HealthPhotoRepository repo;
    private final HealthRecordPhotoHandler handler;

    @Transactional
    public List<FileSummary> bind(UUID farm, UUID record, List<UUID> attachmentIds) {
        UUID actor = guard.lock(farm, false);
        if (!repo.exists(farm, record)) throw notFound();
        // A lost response must replay the same ordered set, not append it a second time.
        bindings.bind(new Caller(actor, farm, AccessChannel.TENANT),
                new BindingTarget(farm, Purpose.HEALTH_RECORD_EVIDENCE, record, attachmentIds.getFirst()), attachmentIds);
        return list(farm, record, actor);
    }

    @Transactional(readOnly = true)
    public List<FileSummary> list(UUID farm, UUID record) {
        return list(farm, record, guard.authorize(farm, false));
    }

    private List<FileSummary> list(UUID farm, UUID record, UUID actor) {
        if (!repo.exists(farm, record)) throw notFound();
        var caller = new Caller(actor, farm, AccessChannel.TENANT);
        handler.authorizeParent(caller, new Scope(farm, actor, Purpose.HEALTH_RECORD_EVIDENCE, record, null), false);
        return repo.photos(farm, record).stream()
                .map(p -> new FileSummary(p.id(), p.fileName(), p.mediaType(), p.bytes(), State.valueOf(p.state()),
                        AttachmentLinks.path(caller, p.id()) + "/content"))
                .toList();
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
