package com.smartcattle.core_service.domain.attachment.api;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Message integration inside its existing transaction; Attachment owns locking and file lifecycle. */
public interface AttachmentBindings {
    List<FileSummary> bind(Caller caller, BindingTarget target, List<UUID> ids);
    Map<UUID, List<FileSummary>> listForResources(Caller caller, Purpose purpose, List<UUID> resourceIds);
    List<FileSummary> bindDraft(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids);
    void lockSupportTicket(Caller caller, UUID ticketId);
}
