package com.smartcattle.core_service.domain.notifications.repository;

import lombok.RequiredArgsConstructor;
import com.smartcattle.core_service.domain.notifications.api.HealthNotifications;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class HealthNotificationRepository implements HealthNotifications {
    private final JdbcTemplate jdbc;

    /** Only the saved observation determines priority; this is not a medical inference. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void recorded(UUID farm,UUID record) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,h.farm_id,'HEALTH','Ghi nhận sức khỏe mới',
                    'Mức độ đã ghi nhận: ' || CASE h.severity
                        WHEN 'SEVERE' THEN 'Nặng' WHEN 'MODERATE' THEN 'Trung bình' ELSE 'Nhẹ' END || '.',
                    CASE WHEN h.severity='SEVERE' THEN 'HIGH' ELSE 'NORMAL' END,'HEALTH_RECORD',h.id,
                    'HEALTH_RECORDED',jsonb_build_object('severity',h.severity)
                FROM health_records h
                JOIN farms f ON f.id=h.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=h.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE h.farm_id=? AND h.id=?
                  AND (p.id IS NULL OR ('HEALTH'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,related_resource_id)
                    WHERE type='HEALTH' AND related_resource_type='HEALTH_RECORD' DO NOTHING
                """,farm,record);
    }
}
