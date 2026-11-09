package com.smartcattle.core_service.domain.fieldrequest.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** In-app WORK notifications for field requests; same preference filter as WorkNotificationRepository. */
@Repository
@RequiredArgsConstructor
public class FieldRequestNotificationRepository {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void created(UUID farm, UUID request) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,related_resource_type,related_resource_id,event_code,event_params)
                SELECT gen_random_uuid(),m.user_id,r.farm_id,'WORK',
                    CASE r.request_type WHEN 'SUPPLY' THEN 'Yêu cầu vật tư mới' WHEN 'ISOLATION' THEN 'Đề nghị cách ly bò'
                        ELSE 'Đề nghị chuyển chuồng' END,
                    CASE WHEN r.already_moved_at IS NOT NULL THEN 'Bò đã được chuyển, chờ bạn xác nhận để ghi sổ.'
                        ELSE 'Mở yêu cầu để duyệt, giao việc hoặc từ chối.' END,
                    CASE r.urgency WHEN 'URGENT' THEN 'HIGH' ELSE 'NORMAL' END,'FIELD_REQUEST',r.id,'FIELD_REQUEST_CREATED',
                    jsonb_build_object('requestType',r.request_type,'alreadyMoved',r.already_moved_at IS NOT NULL)
                FROM field_requests r JOIN farms f ON f.id=r.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=r.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE r.farm_id=? AND r.id=? AND m.user_id<>r.requested_by
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, farm, request);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void decided(UUID farm, UUID request) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,related_resource_type,related_resource_id,event_code,event_params)
                SELECT gen_random_uuid(),r.requested_by,r.farm_id,'WORK',
                    CASE r.status WHEN 'REJECTED' THEN 'Yêu cầu bị từ chối' WHEN 'ASSIGNED' THEN 'Yêu cầu đã được duyệt'
                        ELSE 'Yêu cầu đã xử lý xong' END,
                    CASE r.status WHEN 'REJECTED' THEN COALESCE(r.decision_note,'Chủ trại đã từ chối yêu cầu.')
                        WHEN 'ASSIGNED' THEN 'Chủ trại đã giao việc. Xem trong việc hôm nay.'
                        ELSE 'Chủ trại đã ghi nhận yêu cầu.' END,'NORMAL','FIELD_REQUEST',r.id,'FIELD_REQUEST_DECIDED',
                    jsonb_strip_nulls(jsonb_build_object('status',r.status,'decisionNote',CASE WHEN r.status='REJECTED' THEN r.decision_note END))
                FROM field_requests r JOIN farms f ON f.id=r.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.id=r.requester_membership_id AND m.status='ACTIVE'
                JOIN users u ON u.id=r.requested_by AND u.enabled=true
                LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE r.farm_id=? AND r.id=? AND r.decided_by IS DISTINCT FROM r.requested_by
                  AND (p.id IS NULL OR ('WORK'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels)))
                """, farm, request);
    }
}
