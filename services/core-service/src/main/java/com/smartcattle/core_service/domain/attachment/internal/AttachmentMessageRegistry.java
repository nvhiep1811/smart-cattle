package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageAccess;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageLinks;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import org.springframework.stereotype.Component;

/** Separate from image-only vaccination extensions; every message purpose has exactly one owner. */
@Component
final class AttachmentMessageRegistry {
    private static final Set<Purpose> MESSAGES=Set.of(Purpose.FARM_CHAT_MESSAGE,
            Purpose.SUPPORT_CONVERSATION_MESSAGE,Purpose.SUPPORT_TICKET_MESSAGE);
    private final Map<Purpose,AttachmentMessageAccess> access;
    private final Map<Purpose,AttachmentMessageLinks> links;

    AttachmentMessageRegistry(List<AttachmentMessageAccess> access, List<AttachmentMessageLinks> links) {
        this.access=register(access,AttachmentMessageAccess::supports);
        this.links=register(links,AttachmentMessageLinks::supports);
    }

    AttachmentMessageAccess access(Purpose purpose) { return require(access,purpose); }
    AttachmentMessageLinks links(Purpose purpose) { return require(links,purpose); }

    private static <T> Map<Purpose,T> register(List<T> owners, BiPredicate<T,Purpose> supports) {
        var result=new EnumMap<Purpose,T>(Purpose.class);
        for(var owner:owners) for(var purpose:Purpose.values()) {
            if(!supports.test(owner,purpose))continue;
            if(!MESSAGES.contains(purpose) || result.putIfAbsent(purpose,owner)!=null)
                throw new IllegalStateException("Unsupported or duplicate attachment message owner: "+purpose);
        }
        if(!result.keySet().equals(MESSAGES))throw new IllegalStateException("Missing attachment message owner");
        return Map.copyOf(result);
    }

    private static <T> T require(Map<Purpose,T> owners,Purpose purpose) {
        var owner=purpose==null?null:owners.get(purpose);
        if(owner==null)throw new AppException(ErrorCode.FORBIDDEN);
        return owner;
    }
}
