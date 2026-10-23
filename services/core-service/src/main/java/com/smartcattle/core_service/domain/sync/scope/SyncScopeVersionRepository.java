package com.smartcattle.core_service.domain.sync.scope;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SyncScopeVersionRepository {
    private final JdbcTemplate jdbc;

    public int increment(UUID membershipId, UUID farmId, long maximum) {
        return jdbc.update("""
                update farm_memberships
                   set sync_scope_version = sync_scope_version + 1
                 where id = ? and farm_id = ? and sync_scope_version < ?
                """, membershipId, farmId, maximum);
    }
}
