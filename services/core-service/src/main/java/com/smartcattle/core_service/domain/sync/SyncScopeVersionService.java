package com.smartcattle.core_service.domain.sync;

import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Advances the visibility watermark of a farm membership inside the source
 * mutation transaction. It does not authorize the caller or change access.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncScopeVersionService implements ScopeVersionUpdater {
    private static final long MAX_VERSION = Long.MAX_VALUE;

    private final JdbcTemplate jdbc;

    public void touch(UUID farmId, UUID membershipId) {
        if (farmId == null || membershipId == null) {
            throw new IllegalArgumentException("Sync scope farm and membership are required");
        }
        int updated = jdbc.update("""
                update farm_memberships
                   set sync_scope_version = sync_scope_version + 1
                 where id = ? and farm_id = ? and sync_scope_version < ?
                """, membershipId, farmId, MAX_VERSION);
        if (updated != 1) {
            throw new IllegalArgumentException("Sync scope membership does not belong to farm");
        }
    }
}
