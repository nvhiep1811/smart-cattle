package com.smartcattle.core_service.domain.notifications.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class WorkReminderRepository {
    private final JdbcTemplate jdbc;

    public List<UUID> activeFarmsAfter(UUID cursor) {
        return jdbc.query("""
                SELECT id FROM farms WHERE status='ACTIVE'
                  AND (CAST(? AS uuid) IS NULL OR id>?) ORDER BY id LIMIT 100
                """,(rs,n)->rs.getObject("id",UUID.class),cursor,cursor);
    }

    public boolean lockActiveFarm(UUID farm) {
        var status=jdbc.query("SELECT status FROM farms WHERE id=? FOR UPDATE",
                (rs,n)->rs.getString("status"),farm);
        return !status.isEmpty() && "ACTIVE".equals(status.getFirst());
    }

    /** Scheduler result remains the number of new IN_APP reminders, not external intents. */
    public int inboxCount(UUID farm) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND type='SCHEDULE'",Integer.class,farm);
    }
}
