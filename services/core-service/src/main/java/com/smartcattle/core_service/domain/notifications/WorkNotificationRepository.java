package com.smartcattle.core_service.domain.notifications;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class WorkNotificationRepository {
    private final JdbcTemplate jdbc;

    @Transactional(propagation=Propagation.MANDATORY)
    public void completed(UUID farm,UUID task,UUID actor) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK','Công việc đã hoàn thành',
                    'Một công việc đã hoàn thành. Mở chi tiết để xem kết quả.','NORMAL','WORK_TASK',t.id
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
                    related_resource_type,related_resource_id)
                SELECT ?,m.user_id,t.farm_id,'WORK','Công việc được phân công',
                    'Bạn có công việc được phân công. Mở chi tiết để xem lịch và nội dung thực hiện.',
                    'NORMAL','WORK_TASK',t.id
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
