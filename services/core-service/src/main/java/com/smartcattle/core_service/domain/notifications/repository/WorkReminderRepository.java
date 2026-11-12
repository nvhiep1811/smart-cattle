package com.smartcattle.core_service.domain.notifications.repository;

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

    /** Scheduler result remains the number of new IN_APP reminders, not external intents. */
    public int inboxCount(UUID farm) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND type='SCHEDULE'",Integer.class,farm);
    }

    /**
     * Given work not started half an hour after its time: the owners hear of it once. Not when the assignee already
     * said it cannot be done, and only for the last hours, so a first run does not raise a backlog.
     */
    public int insertLateStart(UUID farm, LocalDateTime now, java.time.Duration late, java.time.Duration lookBack) {
        return jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,reminder_scheduled_at)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'SCHEDULE','Việc trễ giờ chưa bắt đầu',
                    LEFT(COALESCE(t.title,'Công việc') || ' · ' || COALESCE(NULLIF(am.farm_display_name,''),NULLIF(au.display_name,''),au.username)
                        || ': lịch ' || to_char(coalesce(t.planned_starts_at,t.scheduled_at),'HH24:MI DD/MM') || ', chưa bắt đầu.',500),
                    'HIGH','WORK_TASK',t.id,coalesce(t.planned_starts_at,t.scheduled_at)+CAST(? AS interval)
                FROM work_tasks t
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships am ON am.id=t.assigned_membership_id
                JOIN users au ON au.id=am.user_id
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE' AND m.id<>t.assigned_membership_id
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.status='PLANNED'
                  AND (t.vaccination_schedule_id IS NULL OR t.planned_starts_at IS NOT NULL)
                  AND coalesce(t.planned_starts_at,t.scheduled_at)+CAST(? AS interval) BETWEEN CAST(? AS timestamp) AND CAST(? AS timestamp)
                  AND NOT EXISTS (SELECT 1 FROM work_task_specs s WHERE s.farm_id=t.farm_id AND s.work_task_id=t.id AND s.blocked_reason IS NOT NULL)
                  AND (p.id IS NULL OR ('SCHEDULE'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
                    WHERE reminder_scheduled_at IS NOT NULL DO NOTHING
                """,interval(late),farm,interval(late),now.minus(lookBack),now);
    }

    /** A returned task still not handed in again by its redo time: the owners and the assignee hear of it once. */
    public int insertRedoOverdue(UUID farm, LocalDateTime now, java.time.Duration lookBack) {
        return jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,reminder_scheduled_at)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'SCHEDULE','Quá hạn làm lại',
                    LEFT(COALESCE(t.title,'Công việc') || ' · ' || COALESCE(NULLIF(am.farm_display_name,''),NULLIF(au.display_name,''),au.username)
                        || ': hạn làm lại ' || to_char(s.redo_due_at,'HH24:MI DD/MM') || COALESCE('. ' || s.decision_note,''),500),
                    'HIGH','WORK_TASK',t.id,s.redo_due_at
                FROM work_task_specs s
                JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id AND t.status IN ('PLANNED','IN_PROGRESS')
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships am ON am.id=t.assigned_membership_id
                JOIN users au ON au.id=am.user_id
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.status='ACTIVE'
                    AND (m.farm_role='FARM_OWNER' OR m.id=t.assigned_membership_id)
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE s.farm_id=? AND s.review_state='RETURNED'
                  AND s.redo_due_at BETWEEN CAST(? AS timestamp) AND CAST(? AS timestamp)
                  AND (p.id IS NULL OR ('SCHEDULE'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
                    WHERE reminder_scheduled_at IS NOT NULL DO NOTHING
                """,farm,now.minus(lookBack),now);
    }

    private static String interval(java.time.Duration d) { return d.toMinutes() + " minutes"; }
}
