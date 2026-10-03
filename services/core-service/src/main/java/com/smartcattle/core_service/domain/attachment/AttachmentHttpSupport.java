package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.AccessChannel;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.State;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.UUID;
import java.util.Set;
import java.util.Locale;
import org.springframework.security.core.context.SecurityContextHolder;

final class AttachmentHttpSupport {
    private AttachmentHttpSupport() {}
    static Caller caller(UUID farm,AccessChannel channel) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user)) throw new AppException(ErrorCode.UNAUTHORIZED);
        return new Caller(user.getId(),channel==AccessChannel.ADMIN?null:farm,channel);
    }
    static String path(Caller caller,UUID id) {
        return "/api/v1/"+(caller.channel()==AccessChannel.ADMIN?"admin/":"")+"attachments/"+id;
    }
    static String mediaType(String value) {
        if(value==null || !Set.of("image/png","image/jpeg","application/pdf").contains(value)) throw new AppException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        return value;
    }
    static IntentRequest intent(IntentRequest value) {
        if(value==null || value.declaredMediaType()==null) throw new AppException(ErrorCode.INVALID_INPUT);
        String type=mediaType(value.declaredMediaType().strip().toLowerCase(Locale.ROOT));
        long limit=type.equals("application/pdf")?10485760:5242880;
        if(value.expectedBytes()>limit) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
        return value;
    }
    static Metadata paths(Caller caller,Metadata metadata) {
        String path=path(caller,metadata.id());
        return new Metadata(metadata.id(),metadata.state(),metadata.fileName(),metadata.mediaType(),metadata.sizeBytes(),metadata.expiresAt(),
                metadata.state()==State.PENDING_UPLOAD || metadata.state()==State.QUARANTINED || metadata.state()==State.READY?path+"/content":null,
                path,metadata.state()==State.BOUND?path+"/content":null);
    }
}
