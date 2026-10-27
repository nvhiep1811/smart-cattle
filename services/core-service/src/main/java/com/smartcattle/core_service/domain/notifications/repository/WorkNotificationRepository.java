package com.smartcattle.core_service.domain.notifications.repository;

import lombok.RequiredArgsConstructor;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class WorkNotificationRepository implements WorkNotifications {
    private final JdbcTemplate jdbc;

    @Transactional(propagation=Propagation.MANDATORY)
    public void replanRequired(UUID farm,UUID task) {
        jdbc.update("""
                insert into notifications(id,recipient_user_id,farm_id,type,title,content,priority,related_resource_type,related_resource_id,work_time_event_key,event_code,event_params)
                select gen_random_uuid(),m.user_id,t.farm_id,'WORK','Cần kiểm tra lại khung giờ',
                    'Một công việc chưa có chỗ trong lịch. Mở chi tiết và bổ sung hoặc lập lại khung giờ.','NORMAL','WORK_TASK',t.id,
                    t.id::text||':'||t.scheduled_at::text||':'||coalesce(t.time_plan_version,0)::text,'WORK_REPLAN_REQUIRED','{}'::jsonb
                from work_tasks t join farms f on f.id=t.farm_id and f.status='ACTIVE'
                join farm_memberships m on m.farm_id=t.farm_id and m.farm_role='FARM_OWNER' and m.status='ACTIVE'
                join users u on u.id=m.user_id and u.enabled=true
                left join notification_preferences p on p.farm_membership_id=m.id
                where t.farm_id=? and t.id=? and t.timing_state='REPLAN_REQUIRED' and t.status in ('PLANNED','IN_PROGRESS')
                  and (p.id is null or ('WORK'=any(p.enabled_types) and 'IN_APP'=any(p.channels)))
                on conflict (farm_id,recipient_user_id,work_time_event_key) where work_time_event_key is not null do nothing
                """,farm,task);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void completed(UUID farm,UUID task,UUID actor) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK','Công việc đã hoàn thành',
                    'Một công việc đã hoàn thành. Mở chi tiết để xem kết quả.','NORMAL','WORK_TASK',t.id,'WORK_COMPLETED','{}'::jsonb
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=? AND t.source_type='STANDALONE' AND t.status='COMPLETED'
                  AND m.user_id<>?
                  AND EXISTS (SELECT 1 FROM farm_memberships executor WHERE executor.farm_id=t.farm_id
                    AND executor.user_id=? AND executor.farm_role='FIELD_WORKER' AND executor.status='ACTIVE')
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """,farm,task,actor,actor);
    }

    /** Called only for a newly inserted task or an actual assignee change, inside its transaction.
     * Existing command/farm locks and INSERT ON CONFLICT protect event replay.
     * Quiet hours do not suppress the passive inbox; no external delivery happens here.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assigned(UUID farm, UUID task) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,event_code,event_params)
                SELECT ?,m.user_id,t.farm_id,'WORK','Công việc được phân công',
                    'Bạn có công việc được phân công. Mở chi tiết để xem lịch và nội dung thực hiện.',
                    'NORMAL','WORK_TASK',t.id,'WORK_ASSIGNED','{}'::jsonb
                FROM work_tasks t
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.id=t.assigned_membership_id AND m.farm_id=t.farm_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=? AND t.status='PLANNED'
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, UUID.randomUUID(),farm,task);
    }
}
