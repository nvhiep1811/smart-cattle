package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/** Fresh SQL grant, not the token's membership cache. No transaction spans storage I/O. */
@Service
@RequiredArgsConstructor
public class DiagnosisImageReadService {
    private final JdbcTemplate jdbc;
    public record ReadTarget(UUID actorId,UUID farmId,UUID diagnosisId,String objectKey,String mediaType) {}
    public ReadTarget authorize(UUID farm,UUID diagnosis) {
        if(farm==null) throw new AppException(ErrorCode.INVALID_INPUT,"X-Farm-Id is required");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User actor)) throw new AppException(ErrorCode.UNAUTHORIZED);
        return target(actor.getId(),farm,diagnosis);
    }
    public void recheck(ReadTarget before) {
        ReadTarget current=target(before.actorId(),before.farmId(),before.diagnosisId());
        if(!current.equals(before)) throw new AppException(ErrorCode.FORBIDDEN);
    }
    private ReadTarget target(UUID actor,UUID farm,UUID diagnosis) {
        return jdbc.query("""
            SELECT d.image_object_key,d.media_type FROM diagnosis_records d
            JOIN farms f ON f.id=d.farm_id JOIN farm_memberships m ON m.farm_id=f.id AND m.user_id=?
            JOIN users u ON u.id=m.user_id
            WHERE d.farm_id=? AND d.id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true
                AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER')
            """,(r,i) -> new ReadTarget(actor,farm,diagnosis,r.getString(1),r.getString(2)),actor,farm,diagnosis)
            .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }
}
