package com.smartcattle.core_service.domain.sync;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Fresh binding, not a claim copied from the JWT or a cached JPA membership. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncCursorAccess {
    private final CattleCommandGuard guard;
    private final JdbcTemplate jdbc;

    public Binding lock(UUID farmId, UUID deviceId) {
        if (deviceId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        UUID userId = guard.lock(farmId, false);
        // Under REPEATABLE READ a plain SELECT can retain grants from before the farm-lock wait.
        // Lock the grant rows too: a concurrent change must abort that stale transaction.
        return jdbc.query("""
                SELECT m.id, m.farm_role, m.sync_scope_version
                FROM sync_devices d
                JOIN farm_memberships m ON m.id=d.farm_membership_id AND m.user_id=d.user_id
                JOIN users u ON u.id=d.user_id
                JOIN farms f ON f.id=m.farm_id
                WHERE d.id=? AND d.user_id=? AND m.farm_id=?
                  AND d.status='ACTIVE' AND m.status='ACTIVE' AND f.status='ACTIVE'
                  AND u.enabled=TRUE AND u.platform_role IS NULL
                  AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                FOR SHARE OF d, m, u
                """, (r, n) -> new Binding(farmId, userId, r.getObject("id", UUID.class), deviceId,
                        r.getString("farm_role"), r.getLong("sync_scope_version")), deviceId, userId, farmId)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public record Binding(UUID farmId, UUID userId, UUID membershipId, UUID deviceId,
            String farmRole, long scopeVersion) { }
}
