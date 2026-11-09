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

    public int insertDue(UUID farm, LocalDateTime now, LocalDateTime until) {
        return jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,reminder_scheduled_at,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'SCHEDULE','Công việc sắp đến giờ',
                    CASE WHEN t.vaccination_schedule_id IS NOT NULL AND t.planned_starts_at IS NULL
                        THEN 'Ngày thực hiện: ' || to_char(t.scheduled_at,'DD/MM/YYYY') || '; chưa xác định giờ.'
                        ELSE 'Lịch thực hiện: ' || to_char(coalesce(t.planned_starts_at,t.scheduled_at),'DD/MM/YYYY HH24:MI') || '.' END
                        || CASE WHEN t.timing_state='REPLAN_REQUIRED' THEN ' Cần phân công lại khung giờ.' ELSE '' END,'NORMAL',
                    'WORK_TASK',t.id,coalesce(t.planned_starts_at,t.scheduled_at),'WORK_DUE',
                    jsonb_build_object('scheduledAt',to_char(coalesce(t.planned_starts_at,t.scheduled_at),'YYYY-MM-DD"T"HH24:MI:SS.US'),
                        'dateOnly',t.vaccination_schedule_id IS NOT NULL AND t.planned_starts_at IS NULL,
                        'replanRequired',t.timing_state='REPLAN_REQUIRED')
                FROM work_tasks t
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.id=t.assigned_membership_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.status IN ('PLANNED','IN_PROGRESS') AND (
                    (t.vaccination_schedule_id IS NOT NULL AND t.planned_starts_at IS NULL AND t.scheduled_at::date BETWEEN CAST(? AS date) AND CAST(? AS date)) OR
                    ((t.vaccination_schedule_id IS NULL OR t.planned_starts_at IS NOT NULL) AND coalesce(t.planned_starts_at,t.scheduled_at) BETWEEN ? AND ?))
                  AND (p.id IS NULL OR ('SCHEDULE'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
                  WHERE reminder_scheduled_at IS NOT NULL DO NOTHING
                """,farm,now,until,now,until);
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

    /** Called under the same farm lock as assigned-task reminders and source commands. */
    public int insertUnassignedDue(UUID farm, LocalDateTime now, LocalDateTime until) {
        return jdbc.update("""
                WITH reminder_window AS (
                    SELECT CAST(? AS uuid) farm, CAST(? AS timestamp) starts, CAST(? AS timestamp) ends
                ), candidates AS (
                    SELECT s.id,s.farm_id,'CARE_SCHEDULE' resource_type,s.scheduled_at at,false date_only
                    FROM care_schedules s CROSS JOIN reminder_window w
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL
                      AND s.status IN ('PLANNED','IN_PROGRESS') AND s.scheduled_at BETWEEN w.starts AND w.ends
                      AND NOT EXISTS (SELECT 1 FROM care_records r WHERE r.farm_id=s.farm_id AND r.schedule_id=s.id AND r.record_status='ACTIVE')
                    UNION ALL
                    SELECT s.id,s.farm_id,'FEEDING_SCHEDULE',d.day::date+s.scheduled_time,false
                    FROM feeding_schedules s CROSS JOIN reminder_window w
                    CROSS JOIN LATERAL generate_series(w.starts::date::timestamp,w.ends::date::timestamp,interval '1 day') d(day)
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL
                      AND s.status IN ('PLANNED','IN_PROGRESS')
                      AND d.day::date>=s.start_date AND (s.end_date IS NULL OR d.day::date<=s.end_date)
                      AND d.day::date+s.scheduled_time BETWEEN w.starts AND w.ends
                      AND NOT EXISTS (SELECT 1 FROM daily_feed_logs r WHERE r.farm_id=s.farm_id
                          AND r.schedule_id=s.id AND r.occurrence_at=d.day::date+s.scheduled_time AND r.status='ACTIVE')
                    UNION ALL
                    SELECT s.id,s.farm_id,'VACCINATION_SCHEDULE',s.scheduled_date+coalesce(p.start_time,'00:00'::time),p.id IS NULL
                    FROM vaccination_schedules s CROSS JOIN reminder_window w
                    LEFT JOIN work_time_plans p ON p.farm_id=s.farm_id AND p.vaccination_schedule_id=s.id
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL
                      AND s.status IN ('PLANNED','IN_PROGRESS')
                      AND ((p.id IS NULL AND s.scheduled_date BETWEEN w.starts::date AND w.ends::date) OR
                        (p.id IS NOT NULL AND s.scheduled_date+p.start_time BETWEEN w.starts AND w.ends))
                      AND EXISTS (SELECT 1 FROM vaccination_targets t WHERE t.farm_id=s.farm_id
                          AND t.schedule_id=s.id AND t.selected AND t.status IN ('PENDING','POSTPONED'))
                )
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,reminder_scheduled_at,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,s.farm_id,'SCHEDULE','Lịch chưa được phân công',
                    CASE WHEN s.date_only THEN 'Ngày thực hiện: ' || to_char(s.at,'DD/MM/YYYY') || '; chưa xác định giờ.'
                        ELSE 'Lịch thực hiện: ' || to_char(s.at,'DD/MM/YYYY HH24:MI') || '.' END || ' Vui lòng phân công người thực hiện.',
                    'NORMAL',s.resource_type,s.id,s.at,'UNASSIGNED_DUE',
                    jsonb_build_object('scheduledAt',to_char(s.at,'YYYY-MM-DD"T"HH24:MI:SS.US'),'dateOnly',s.date_only)
                FROM candidates s
                JOIN farms f ON f.id=s.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=s.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE (p.id IS NULL OR ('SCHEDULE'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
                    WHERE reminder_scheduled_at IS NOT NULL DO NOTHING
                """,farm,now,until);
    }
}
