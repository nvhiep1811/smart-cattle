package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentPurposeHandler;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class AttachmentPurposeRegistry {
    private final Map<Purpose,AttachmentPurposeHandler> handlers=new EnumMap<>(Purpose.class);
    public AttachmentPurposeRegistry(List<AttachmentPurposeHandler> extensions) {
        for(var extension:extensions) {
            if(handlers.putIfAbsent(extension.purpose(),extension)!=null) throw new IllegalStateException("Duplicate attachment purpose handler");
        }
    }
    public boolean handles(Purpose purpose) {return handlers.containsKey(purpose);}
    public AttachmentPurposeHandler require(Purpose purpose) {
        var handler=handlers.get(purpose);
        if(handler==null) throw new AppException(ErrorCode.FORBIDDEN);
        return handler;
    }
}
