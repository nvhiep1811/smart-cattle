package com.smartcattle.core_service.domain.support.repository;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class SupportTicketNotificationRepository {
    private final JdbcTemplate jdbc;
    public enum Event { REPLY, STATUS_CHANGED, AUTO_CLOSED }

    /** Call only for a new accepted event, while holding the workflow ticket lock. A null actor is the system.
     * Passive inbox delivery uses the current eligibility/preferences snapshot; no external IO.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(UUID ticket, UUID actor, Event event) {
        String title = switch (event) {
            case REPLY -> "Yêu cầu hỗ trợ có phản hồi mới";
            case STATUS_CHANGED -> "Trạng thái yêu cầu hỗ trợ đã thay đổi";
            case AUTO_CLOSED -> "Yêu cầu hỗ trợ đã tự đóng";
        };
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,event_code,event_params)
                SELECT ?,t.created_by,t.farm_id,'SYSTEM',?,
                    'Mở yêu cầu hỗ trợ để xem cập nhật.','NORMAL','SUPPORT_TICKET',t.id,?,'{}'::jsonb
                FROM support_tickets t
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.user_id=t.created_by AND m.status='ACTIVE'
                JOIN users u ON u.id=t.created_by AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE t.id=? AND (?::uuid IS NULL OR t.created_by<>?::uuid)
                  AND (p.id IS NULL OR ('SYSTEM'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, UUID.randomUUID(), title, "SUPPORT_" + event.name(), ticket, actor, actor);
    }
}
