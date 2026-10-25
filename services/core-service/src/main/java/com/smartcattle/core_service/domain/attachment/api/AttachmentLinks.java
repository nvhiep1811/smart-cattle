package com.smartcattle.core_service.domain.attachment.api;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import java.util.UUID;

/** Relative application links only; this helper never authorizes access or exposes storage URLs. */
public final class AttachmentLinks {
    private AttachmentLinks() { }
    public static String path(Caller caller,UUID id) {
        return "/api/v1/"+(caller.channel()==AccessChannel.ADMIN?"admin/":"")+"attachments/"+id;
    }
    public static Metadata paths(Caller caller,Metadata metadata) {
        String path=path(caller,metadata.id());
        return new Metadata(metadata.id(),metadata.state(),metadata.fileName(),metadata.mediaType(),metadata.sizeBytes(),metadata.expiresAt(),
                metadata.state()==State.PENDING_UPLOAD || metadata.state()==State.QUARANTINED || metadata.state()==State.READY?path+"/content":null,
                path,metadata.state()==State.BOUND?path+"/content":null);
    }
}
