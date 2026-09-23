package com.smartcattle.core_service.domain.platform.farm;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformFarmAuditRepository {
    private final JdbcTemplate jdbc;

    public List<PlatformFarmAuditView> list(UUID farmId, int size, long offset) {
        return jdbc.query("""
                SELECT id,farm_id,actor_id,from_status,to_status,from_version,to_version,reason,created_at
                FROM farm_status_audit_logs WHERE farm_id=?
                ORDER BY to_version DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new PlatformFarmAuditView(
                rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("actor_id", UUID.class), rs.getString("from_status"), rs.getString("to_status"),
                rs.getLong("from_version"), rs.getLong("to_version"), rs.getString("reason"),
                rs.getTimestamp("created_at").toInstant()), farmId, size, offset);
    }

    public long count(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Long.class, farmId);
    }
}
