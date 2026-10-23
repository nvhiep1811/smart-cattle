package com.smartcattle.core_service.domain.attachment.spi;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.util.List;
import java.util.UUID;

/** Message-owned link persistence, invoked inside the existing authorized binding transaction. */
public interface AttachmentMessageLinks {
    boolean supports(Purpose purpose);
    List<UUID> boundIds(Caller caller, BindingTarget target, UUID draftId);
    List<UUID> messageIds(UUID farm, UUID attachment, Purpose purpose);
    List<AttachmentMessageRow> messageRows(Caller caller, Purpose purpose, List<UUID> resources);
    void insertDraftConsumption(Caller caller, BindingTarget target, UUID draftId);
    void insertLink(Caller caller, BindingTarget target, UUID draftId, Purpose origin, UUID attachmentId, int position);
}
