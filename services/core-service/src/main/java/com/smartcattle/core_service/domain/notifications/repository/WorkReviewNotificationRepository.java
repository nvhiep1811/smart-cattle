package com.smartcattle.core_service.domain.notifications.repository;

import lombok.RequiredArgsConstructor;
import com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Inbox-only for now: these notices are not canonical notification events, so they get no Push or email. */
@Repository
@RequiredArgsConstructor
public class WorkReviewNotificationRepository implements WorkReviewNotifications {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void handedIn(UUID farm, UUID task, UUID actor) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT(COALESCE(NULLIF(em.farm_display_name,''),NULLIF(eu.display_name,''),eu.username)||' nộp kết quả',200),
                    LEFT(COALESCE(t.title,'Công việc')||' · chờ bạn duyệt',500),'NORMAL','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                JOIN farm_memberships em ON em.farm_id=t.farm_id AND em.user_id=?
                JOIN users eu ON eu.id=em.user_id
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=? AND m.user_id<>?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, actor, farm, task, actor);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void returned(UUID farm, UUID task) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK','Việc cần làm lại',
                    LEFT(COALESCE(t.title,'Công việc')||': '||COALESCE(s.decision_note,''),500),'HIGH','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                JOIN farm_memberships m ON m.id=t.assigned_membership_id AND m.farm_id=t.farm_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, farm, task);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void blocked(UUID farm, UUID task, UUID actor) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT(COALESCE(NULLIF(em.farm_display_name,''),NULLIF(eu.display_name,''),eu.username)||' báo không làm được',200),
                    LEFT(COALESCE(t.title,'Công việc')||': '||CASE s.blocked_reason WHEN 'MISSING_SUPPLY' THEN 'thiếu vật tư'
                        WHEN 'NO_CATTLE' THEN 'không thấy bò' WHEN 'EQUIPMENT' THEN 'thiết bị hỏng' ELSE 'lý do khác' END
                        ||COALESCE('. '||s.blocked_note,''),500),'HIGH','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                JOIN farm_memberships em ON em.farm_id=t.farm_id AND em.user_id=?
                JOIN users eu ON eu.id=em.user_id
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=? AND m.user_id<>?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, actor, farm, task, actor);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void suspect(UUID farm, UUID task, String why) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT('Nghi vấn: '||COALESCE(t.title,'Công việc'),200),LEFT(?,500),'HIGH','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, why, farm, task);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appetite(UUID farm, UUID task, String title, String why) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',LEFT(?,200),LEFT(?,500),'NORMAL','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, title, why, farm, task);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void buyerLate(UUID farm, UUID task) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT('Khách chưa tới · '||COALESCE(t.title,'Công việc'),200),
                    'Hết ngày hẹn mà chưa cân & giao bò: không tính trễ cho người làm. Dời giờ tới lấy hoặc huỷ phiếu.',
                    'NORMAL','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                  AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.recipient_user_id=m.user_id
                                  AND n.related_resource_id=t.id AND n.title LIKE 'Khách chưa tới%')
                """, farm, task);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void sick(UUID farm, UUID task, String seen) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT('Dấu hiệu bệnh · '||COALESCE(t.title,'Công việc'),200),LEFT(?,500),'HIGH','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, seen, farm, task);
    }

    @Override
    public void urgentWaiting(UUID farm, UUID task) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id)
                SELECT gen_random_uuid(),m.user_id,t.farm_id,'WORK',
                    LEFT('Khẩn chờ duyệt · '||COALESCE(t.title,'Công việc'),200),'Phiếu khẩn chưa được duyệt','HIGH','WORK_TASK',t.id
                FROM work_tasks t JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.farm_id=? AND t.id=?
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                  AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.recipient_user_id=m.user_id
                                  AND n.related_resource_id=t.id AND n.title LIKE 'Khẩn chờ duyệt%')
                """, farm, task);
    }
}
