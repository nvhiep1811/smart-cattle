package com.smartcattle.core_service.domain.diagnosis.image;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/** Fresh SQL grant pinned to the admitted session. No transaction spans storage I/O. */
@Service
@RequiredArgsConstructor
public class DiagnosisImageReadService {
    private final DiagnosisImageReadRepository images;
    public record ReadTarget(UUID actorId,UUID farmId,UUID diagnosisId,String objectKey,String mediaType,long tokenVersion) {}
    public ReadTarget authorize(UUID farm,UUID diagnosis) {
        if(farm==null) throw new AppException(ErrorCode.INVALID_INPUT,"X-Farm-Id is required");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User actor)) throw new AppException(ErrorCode.UNAUTHORIZED);
        return target(actor.getId(),farm,diagnosis,actor.getTokenVersion());
    }
    public void recheck(ReadTarget before) {
        ReadTarget current=target(before.actorId(),before.farmId(),before.diagnosisId(),before.tokenVersion());
        if(!current.equals(before)) throw new AppException(ErrorCode.FORBIDDEN);
    }
    private ReadTarget target(UUID actor,UUID farm,UUID diagnosis,long tokenVersion) {
        return images.findGrantedImage(actor,farm,diagnosis,tokenVersion)
            .map(image -> new ReadTarget(actor,farm,diagnosis,image.objectKey(),image.mediaType(),tokenVersion))
            .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }
}
