package com.smartcattle.core_service.domain.diagnosis.workflow;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL primitives only; the service owns authorization decisions, lock order and transaction boundaries. */
@Repository
@RequiredArgsConstructor
public class DiagnosisPersistenceQueryRepository {
    private final JdbcTemplate jdbc;

    public boolean lockFarm(UUID farm) {
        return !jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm).isEmpty();
    }

    public boolean lockActor(UUID actor) {
        return !jdbc.queryForList("SELECT id FROM users WHERE id=? FOR SHARE", UUID.class, actor).isEmpty();
    }

    public boolean lockMembership(UUID farm, UUID actor) {
        return !jdbc.queryForList("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=? FOR SHARE",
                UUID.class, farm, actor).isEmpty();
    }

    public boolean hasActiveMembership(UUID farm, UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true)
            """, Boolean.class, farm, actor));
    }

    public boolean lockActiveCattle(UUID farm, UUID cattle) {
        return !jdbc.queryForList("""
            SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL FOR SHARE
            """, UUID.class, farm, cattle).isEmpty();
    }

    public boolean lockActiveCattleForMeteredPreview(UUID farm, UUID cattle) {
        return !jdbc.queryForList("""
                    SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL
                    FOR SHARE
                    """, UUID.class, farm, cattle).isEmpty();
    }
}
