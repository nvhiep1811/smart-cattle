package com.smartcattle.core_service.domain.attachment.api;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;

/** Fresh actor, farm and parent authorization within the caller's transaction. */
public interface AttachmentIntentAccess {
    Scope authorizeIntent(Caller caller, IntentRequest request);
}
