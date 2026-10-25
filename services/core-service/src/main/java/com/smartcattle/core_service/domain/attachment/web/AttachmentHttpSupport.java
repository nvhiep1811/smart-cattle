package com.smartcattle.core_service.domain.attachment.web;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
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
}
