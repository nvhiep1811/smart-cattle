package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VaccinationVerificationNotificationPublisher {
    private final JdbcTemplate jdbc;
    private final EmailOutboxService outbox;
    private final EmailProperties properties;
    private record Recipient(UUID user,String email,boolean inApp,boolean mail) {}
    @Transactional(propagation=Propagation.MANDATORY)
    public void publish(UUID farm,UUID session,long version,String eventType) {
        String key=session+":"+version+":"+eventType;
        var recipients=jdbc.query("""
                SELECT m.user_id,u.email,(p.id IS NULL OR ('HEALTH'=ANY(p.enabled_types) AND 'IN_APP'=ANY(p.channels))) AS in_app,
                  (p.id IS NOT NULL AND 'HEALTH'=ANY(p.enabled_types) AND 'EMAIL'=ANY(p.channels)) AS mail
                FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                 LEFT JOIN notification_preferences p ON p.farm_membership_id=m.id
                WHERE m.farm_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE' AND f.status='ACTIVE'
                 AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL
                """,(r,n)->new Recipient(r.getObject("user_id",UUID.class),r.getString("email"),r.getBoolean("in_app"),r.getBoolean("mail")),farm);
        for(var recipient:recipients){
            if(recipient.inApp())jdbc.update("""
                    INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,related_resource_type,related_resource_id,verification_event_key,event_code,event_params)
                    VALUES (?,?,?,'HEALTH','Đợt tiêm cần kiểm tra','Mở đợt tiêm để kiểm tra vật tư và kết quả xác nhận.','NORMAL','VACCINATION_SESSION',?,?,'VACCINATION_REVIEW',jsonb_build_object('eventType',CAST(? AS text)))
                    ON CONFLICT(farm_id,recipient_user_id,verification_event_key) WHERE related_resource_type='VACCINATION_SESSION' DO NOTHING
                    """,UUID.randomUUID(),recipient.user(),farm,session,key,eventType);
            if(recipient.mail())outbox.enqueue("vaccination:"+farm+":"+key+":"+recipient.user(),new EmailTemplateRequest(
                    EmailTemplate.VACCINATION_REVIEW_NOTICE,recipient.email(),Locale.forLanguageTag(properties.defaultLocale()),
                    Map.of("sessionId",session.toString()),Map.of(),null));
        }
    }
}
