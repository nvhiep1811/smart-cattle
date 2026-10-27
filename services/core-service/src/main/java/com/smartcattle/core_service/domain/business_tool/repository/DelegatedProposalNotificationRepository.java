package com.smartcattle.core_service.domain.business_tool.repository;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Passive WORK inbox only. Never embeds source text, prices, conversations or a bearer capability. */
@Repository @RequiredArgsConstructor
public class DelegatedProposalNotificationRepository {
    private final JdbcTemplate jdbc;
    @Transactional(propagation = Propagation.MANDATORY)
    public void created(UUID farm, UUID proposal) {
        owners(farm, proposal, "CREATED", "Yêu cầu cần phê duyệt", "Nhân viên đã gửi một yêu cầu. Mở chi tiết để kiểm tra và quyết định.");
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdrawn(UUID farm, UUID proposal) {
        owners(farm, proposal, "WITHDRAW", "Nhân viên đã rút yêu cầu", "Một yêu cầu chưa được phê duyệt đã được nhân viên rút lại. Mở chi tiết để xem trạng thái.");
    }
    private void owners(UUID farm, UUID proposal, String event, String title, String content) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,delegated_event_key,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,m.farm_id,'WORK',?,?,'NORMAL',
                    'DELEGATED_PROPOSAL',?,?,?,'{}'::jsonb
                FROM farm_memberships m JOIN farms f ON f.id=m.farm_id AND f.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled AND u.email_verified AND u.platform_role IS NULL
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE m.farm_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                    AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,delegated_event_key) WHERE related_resource_type='DELEGATED_PROPOSAL' DO NOTHING
                """, title, content, proposal, proposal + ":" + event,
                "CREATED".equals(event) ? "DELEGATED_CREATED" : "DELEGATED_WITHDRAWN", farm);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void requester(UUID farm, UUID proposal, UUID requester, String event, String title, String content) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                    related_resource_type,related_resource_id,delegated_event_key,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,m.farm_id,'WORK',?,?,'NORMAL','DELEGATED_PROPOSAL',?,?,?,jsonb_build_object('decision',CAST(? AS text))
                FROM farm_memberships m JOIN farms f ON f.id=m.farm_id AND f.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled AND u.email_verified AND u.platform_role IS NULL
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE m.farm_id=? AND m.user_id=? AND m.farm_role='FIELD_WORKER' AND m.status='ACTIVE'
                    AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                ON CONFLICT (farm_id,recipient_user_id,delegated_event_key) WHERE related_resource_type='DELEGATED_PROPOSAL' DO NOTHING
                """, title, content, proposal, proposal + ":" + event,
                "SUCCEEDED".equals(event) ? "DELEGATED_SUCCEEDED" : "DELEGATED_DECIDED", event, farm, requester);
    }
}
