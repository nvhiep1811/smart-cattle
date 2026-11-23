package com.smartcattle.core_service.domain.farm.repository;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository @RequiredArgsConstructor
public class MembershipSessionRepository {
    private final JdbcTemplate jdbc;
    public record Current(boolean enabled, long tokenVersion, String status, Long requiredAfterGeneration) { }

    public Optional<Current> current(UUID farm, UUID user) {
        return jdbc.query("""
                SELECT u.enabled,u.token_version,m.status,m.required_after_authentication_generation
                FROM farm_memberships m JOIN users u ON u.id=m.user_id WHERE m.farm_id=? AND m.user_id=?
                """, (row, index) -> new Current(row.getBoolean("enabled"), row.getLong("token_version"),
                        row.getString("status"), row.getObject("required_after_authentication_generation", Long.class)), farm, user)
                .stream().findFirst();
    }

    public boolean revoke(UUID farm, UUID membership, UUID user, long generation) {
        return jdbc.update("""
                UPDATE farm_memberships SET required_after_authentication_generation=
                    greatest(coalesce(required_after_authentication_generation,0),?)
                WHERE farm_id=? AND id=? AND user_id=?
                """, generation, farm, membership, user) == 1;
    }

    public boolean lockActiveFarm(UUID farm) {
        return !jdbc.queryForList("SELECT id FROM farms WHERE id=? AND status='ACTIVE' FOR UPDATE", UUID.class, farm).isEmpty();
    }
}
