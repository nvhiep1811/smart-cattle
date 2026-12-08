package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class OwnerAccountOverviewRepository {
    private final JdbcTemplate jdbc;

    record OwnerProfile(String displayName, String email, Instant createdAt) {}
    record FarmMeters(UUID id, String name, boolean active, long scan, long bot) {}

    OwnerProfile profile(UUID owner) {
        return jdbc.queryForObject("""
                SELECT COALESCE(NULLIF(display_name,''),username) AS name,email,created_at FROM users WHERE id=?
                """, (rs, row) -> new OwnerProfile(rs.getString("name"), rs.getString("email"),
                rs.getTimestamp("created_at").toInstant()), owner);
    }

    List<FarmMeters> ownedFarms(UUID owner, AiPeriod period) {
        Timestamp start = Timestamp.from(period.start());
        return jdbc.query("""
                SELECT f.id,f.name,f.status='ACTIVE' AS active,COALESCE(vision.used,0),COALESCE(agent.used,0)
                FROM farms f JOIN farm_memberships m ON m.farm_id=f.id
                LEFT JOIN farm_ai_usage_buckets vision ON vision.farm_id=f.id AND vision.meter='VISION' AND vision.period_start=?
                LEFT JOIN farm_ai_usage_buckets agent ON agent.farm_id=f.id AND agent.meter='AGENT' AND agent.period_start=?
                WHERE m.user_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                ORDER BY f.name,f.id
                """, (rs, row) -> new FarmMeters(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3),
                rs.getLong(4), rs.getLong(5)), start, start, owner);
    }
}
