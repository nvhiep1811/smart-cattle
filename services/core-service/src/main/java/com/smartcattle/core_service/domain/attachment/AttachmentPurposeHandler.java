package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.domain.attachment.AttachmentModels.BindingTarget;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Scope;
import java.util.List;
import java.util.UUID;

/** Domain ACL/link extension only; lifecycle and storage remain owned by attachment. */
public interface AttachmentPurposeHandler {
    Purpose purpose();
    UUID farm(UUID parent);
    void authorizeParent(Caller caller, Scope scope, boolean write);
    void authorizeBinding(Caller caller, BindingTarget target);
    List<UUID> boundIds(BindingTarget target);
    void link(Caller caller, BindingTarget target, List<UUID> ids);
    void authorizeBound(Caller caller, Scope scope, UUID attachment);
}
