package com.smartcattle.core_service.domain.attachment.spi;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import java.util.UUID;

/** Message owner supplies ACL/parent locking; Attachment retains fresh actor/farm checks. */
public interface AttachmentMessageAccess {
    boolean supports(Purpose purpose);
    UUID farm(Purpose purpose, UUID parent);
    void authorizeParent(Caller caller, Scope scope, boolean write);
    void authorizeBinding(Caller caller, BindingTarget target, UUID draftId);
}
