package com.smartcattle.core_service.domain.notifications.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationEventRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public record CurrentEvent(NotificationEvent event, long tokenVersion, Long authenticationCutoff) { }
    private static final TypeReference<Map<String, Object>> PARAMS = new TypeReference<>() { };

    /** Shared current-recipient proof for navigation and external delivery, never an authentication substitute. */
    public Optional<CurrentEvent> current(UUID id, UUID recipient, Instant now) {
        return jdbc.query("""
                SELECT e.*,m.required_after_authentication_generation FROM notification_events e
                JOIN farm_memberships m ON m.id=e.recipient_membership_id AND m.farm_id=e.farm_id AND m.user_id=e.recipient_user_id
                JOIN users u ON u.id=e.recipient_user_id JOIN farms f ON f.id=e.farm_id
                WHERE e.id=? AND e.recipient_user_id=? AND e.expires_at>?
                  AND u.enabled=true AND e.recipient_token_version=u.token_version
                  AND m.status='ACTIVE' AND f.status='ACTIVE' AND m.version=e.recipient_membership_version
                  AND ((m.required_after_authentication_generation IS NULL AND e.recipient_authentication_cutoff=0
                        AND coalesce(e.recipient_had_authentication_cutoff,false)=false)
                    OR (m.required_after_authentication_generation IS NOT NULL AND e.recipient_had_authentication_cutoff=true
                        AND e.recipient_authentication_cutoff=m.required_after_authentication_generation))
                """, (r, n) -> new CurrentEvent(new NotificationEvent(r.getObject("farm_id", UUID.class),
                        r.getObject("recipient_user_id", UUID.class), r.getObject("recipient_membership_id", UUID.class),
                        NotificationEvent.Code.valueOf(r.getString("event_code")), r.getObject("related_resource_id", UUID.class),
                        r.getString("occurrence_revision"), r.getObject("actor_user_id", UUID.class),
                        params(r.getString("event_params")), r.getTimestamp("expires_at").toInstant()), r.getLong("recipient_token_version"),
                        r.getObject("required_after_authentication_generation", Long.class)), id, recipient, Timestamp.from(now)).stream().findFirst();
    }
    private Map<String, Object> params(String value) {
        try { return json.readValue(value, PARAMS); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException("Invalid stored notification metadata"); }
    }

    public Optional<UUID> insert(NotificationEvent event, Instant at) {
        return jdbc.query("""
                INSERT INTO notification_events(id,farm_id,recipient_user_id,recipient_membership_id,
                    recipient_membership_version,recipient_token_version,recipient_authentication_cutoff,recipient_had_authentication_cutoff,
                    type,event_code,related_resource_type,related_resource_id,occurrence_revision,
                    actor_user_id,event_params,created_at,expires_at)
                SELECT ?,m.farm_id,u.id,m.id,m.version,u.token_version,coalesce(m.required_after_authentication_generation,0),
                    m.required_after_authentication_generation IS NOT NULL,
                    ?,?,?,?,?,?,?::jsonb,?,?
                FROM farm_memberships m JOIN users u ON u.id=m.user_id JOIN farms f ON f.id=m.farm_id
                WHERE m.id=? AND m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND u.enabled=true AND f.status='ACTIVE'
                ON CONFLICT(farm_id,recipient_membership_id,event_code,related_resource_id,occurrence_revision) DO NOTHING
                RETURNING id
                """, (row, index) -> row.getObject(1, UUID.class), UUID.randomUUID(), event.code().type().name(), event.code().name(),
                event.code().resourceType(), event.resourceId(), event.revision(), event.actorUserId(), serialize(event),
                Timestamp.from(at), Timestamp.from(event.expiresAt()), event.recipientMembershipId(), event.farmId(), event.recipientUserId())
                .stream().findFirst();
    }

    public void inbox(UUID id, NotificationEvent event, Instant at, String title, String content, String priority) {
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority,sent_at,
                    related_resource_type,related_resource_id,event_code,event_params,source_event_id,work_time_event_key,delegated_event_key,verification_event_key,reminder_scheduled_at)
                VALUES (?,?,?, ?,?,?,?, ?,?,?,?,?::jsonb,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), event.recipientUserId(), event.farmId(), event.code().type().name(), title, content, priority,
                Timestamp.from(at), event.code().resourceType(), event.resourceId(), event.code().presentationCode(), serialize(event), id,
                event.code() == NotificationEvent.Code.WORK_REPLAN_REQUIRED ? event.resourceId() + ":" + event.revision() : null,
                "DELEGATED_PROPOSAL".equals(event.code().resourceType()) ? event.resourceId() + ":" + event.revision() : null,
                event.code() == NotificationEvent.Code.VACCINATION_REVIEW ? event.resourceId() + ":" + event.revision() : null,
                event.code().type() == Type.SCHEDULE ? Timestamp.valueOf(LocalDateTime.parse(event.revision())) : null);
    }

    /** Companion IN_APP inbox row ID for a canonical event, if the IN_APP channel created one. */
    public Optional<UUID> inboxNotificationId(UUID sourceEventId, UUID recipientUserId, UUID farmId) {
        return jdbc.query("""
                SELECT id FROM notifications
                WHERE source_event_id = ? AND recipient_user_id = ? AND farm_id = ?
                """, (row, index) -> row.getObject(1, UUID.class), sourceEventId, recipientUserId, farmId)
                .stream().findFirst();
    }

    public void delivery(UUID id, UUID farm, Channel channel, boolean eligible, Instant at) {
        jdbc.update("""
                INSERT INTO notification_deliveries(id,event_id,farm_id,channel,state,next_attempt_at,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(event_id,channel) DO NOTHING
                """, UUID.randomUUID(), id, farm, channel.name(), eligible ? "PENDING" : "SKIPPED_NO_VERIFIED_EMAIL",
                Timestamp.from(at), Timestamp.from(at), Timestamp.from(at));
    }

    private String serialize(NotificationEvent event) {
        try { return json.writeValueAsString(event.params()); }
        catch (JsonProcessingException invalid) { throw new IllegalArgumentException("Invalid notification parameters", invalid); }
    }
}
