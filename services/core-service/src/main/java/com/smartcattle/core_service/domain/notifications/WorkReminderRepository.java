package com.smartcattle.core_service.domain.notifications;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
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

    public int insertDue(UUID farm, LocalDateTime now, LocalDateTime until) {
        return jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,reminder_scheduled_at)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'SCHEDULE','Công việc sắp đến giờ',
                    'Lịch thực hiện: ' || to_char(t.scheduled_at,'DD/MM/YYYY HH24:MI') || '.','NORMAL',
                    'WORK_TASK',t.id,t.scheduled_at
                FROM work_tasks t
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.id=t.assigned_membership_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.status='PLANNED' AND t.scheduled_at>=? AND t.scheduled_at<=?
                  AND (p.id IS NULL OR ('SCHEDULE'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
                  WHERE reminder_scheduled_at IS NOT NULL DO NOTHING
                """,farm,now,until);
    }
}
