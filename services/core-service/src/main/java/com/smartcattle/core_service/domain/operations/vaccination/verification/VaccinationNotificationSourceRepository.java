package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Saved verification lineage owns authority; notification metadata never supplies a clinical outcome. */
@Repository @RequiredArgsConstructor
public class VaccinationNotificationSourceRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    public record Recipient(UUID userId, UUID membershipId, UUID actorId) { }

    @Override public Set<Code> codes() { return Set.of(Code.VACCINATION_REVIEW); }

    public List<Recipient> recipients(UUID farm, UUID session, long version, String eventType) {
        if (!Set.of("REVIEW_NEEDED", "DISPUTE").contains(eventType)) return List.of();
        return jdbc.query("""
                SELECT m.user_id,m.id,e.actor_id FROM vaccination_execution_sessions s
                JOIN vaccination_execution_events e ON e.farm_id=s.farm_id AND e.session_id=s.id
                    AND e.session_version=? AND e.session_version<=s.version
                JOIN farms f ON f.id=s.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=s.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled AND u.email_verified AND u.platform_role IS NULL
                WHERE s.farm_id=? AND s.id=? AND s.status IN ('SUBMITTED','UNDER_REVIEW','DISPUTED')
                    AND ((?='REVIEW_NEEDED' AND (e.event_type IN ('SUBMIT','AMEND') OR
                        (e.event_type='REVIEW' AND EXISTS(SELECT 1 FROM vaccination_review_decisions d
                            WHERE d.farm_id=e.farm_id AND d.session_id=e.session_id AND d.session_version=e.session_version
                                AND d.reviewer_id=e.actor_id AND d.record_id=e.record_id AND d.outcome='INCONCLUSIVE'))))
                      OR (?='DISPUTE' AND ((e.event_type='REVIEW' AND EXISTS(SELECT 1 FROM vaccination_review_decisions d
                            WHERE d.farm_id=e.farm_id AND d.session_id=e.session_id AND d.session_version=e.session_version
                                AND d.reviewer_id=e.actor_id AND d.record_id=e.record_id AND d.outcome='DISPUTED'))
                        OR (e.event_type='RESOLUTION_DISPUTE' AND EXISTS(SELECT 1 FROM vaccination_session_resolutions r
                            WHERE r.farm_id=e.farm_id AND r.session_id=e.session_id AND r.session_version=e.session_version
                                AND r.actor_id=e.actor_id AND r.kind='DISPUTE')))))
                """, (row, index) -> new Recipient(row.getObject("user_id", UUID.class), row.getObject("id", UUID.class),
                        row.getObject("actor_id", UUID.class)), version, farm, session, eventType, eventType);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        if (event.code() != Code.VACCINATION_REVIEW || !(event.params().get("eventType") instanceof String kind)
                || !event.params().equals(Map.of("eventType", kind))) return false;
        String[] revision = event.revision().split(":", 2);
        if (revision.length != 2 || !revision[1].equals(kind)) return false;
        final long version;
        try { version = Long.parseLong(revision[0]); }
        catch (NumberFormatException invalid) { return false; }
        if (!event.revision().equals(version + ":" + kind)) return false;
        return recipients(event.farmId(), event.resourceId(), version, kind).stream().anyMatch(r ->
                r.userId().equals(event.recipientUserId()) && r.membershipId().equals(event.recipientMembershipId())
                        && r.actorId().equals(event.actorUserId()));
    }
}
