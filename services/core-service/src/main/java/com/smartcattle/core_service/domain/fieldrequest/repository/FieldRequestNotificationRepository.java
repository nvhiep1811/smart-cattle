package com.smartcattle.core_service.domain.fieldrequest.repository;

import lombok.RequiredArgsConstructor;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Field Request owns recipient/resource authority, never another farm's preferences. */
@Repository
@RequiredArgsConstructor
public class FieldRequestNotificationRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    public record Recipient(UUID userId, UUID membershipId, String revision, UUID actor, Map<String, Object> params) { }

    @Override public Set<Code> codes() { return Set.of(Code.FIELD_REQUEST_CREATED, Code.FIELD_REQUEST_DECIDED); }

    public List<Recipient> recipients(UUID farm, UUID request, Code code) {
        if (!codes().contains(code)) return List.of();
        boolean created = code == Code.FIELD_REQUEST_CREATED;
        String condition = created
                ? "r.status='PENDING' AND m.farm_role='FARM_OWNER' AND m.user_id<>r.requested_by"
                : """
                    r.status IN ('ASSIGNED','COMPLETED','REJECTED') AND r.decision IS NOT NULL
                    AND r.decided_by IS NOT NULL AND r.decided_by<>r.requested_by
                    AND m.id=r.requester_membership_id AND m.user_id=r.requested_by
                    AND EXISTS(SELECT 1 FROM farm_memberships owner WHERE owner.farm_id=r.farm_id
                        AND owner.user_id=r.decided_by AND owner.farm_role='FARM_OWNER')
                    """;
        return jdbc.query("""
                SELECT m.user_id,m.id,r.version::text AS revision,r.requested_by,r.decided_by,
                    r.request_type,r.urgency,r.already_moved_at IS NOT NULL AS already_moved,r.status,r.decision_note
                FROM field_requests r JOIN farms f ON f.id=r.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships requester ON requester.id=r.requester_membership_id
                    AND requester.farm_id=r.farm_id AND requester.user_id=r.requested_by
                JOIN farm_memberships m ON m.farm_id=r.farm_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                WHERE r.farm_id=? AND r.id=? AND %s
                """.formatted(condition), (row, index) -> {
                    Map<String, Object> params;
                    if (created) params = Map.of("requestType", row.getString("request_type"),
                            "alreadyMoved", row.getBoolean("already_moved"), "urgency", row.getString("urgency"));
                    else {
                        var values = new LinkedHashMap<String, Object>(); values.put("status", row.getString("status"));
                        if ("REJECTED".equals(row.getString("status")) && row.getString("decision_note") != null)
                            values.put("decisionNote", row.getString("decision_note"));
                        params = Map.copyOf(values);
                    }
                    return new Recipient(row.getObject("user_id", UUID.class), row.getObject("id", UUID.class),
                            row.getString("revision"), row.getObject(created ? "requested_by" : "decided_by", UUID.class), params);
                }, farm, request);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        return recipients(event.farmId(), event.resourceId(), event.code()).stream().anyMatch(r ->
                r.userId().equals(event.recipientUserId()) && r.membershipId().equals(event.recipientMembershipId())
                        && r.revision().equals(event.revision()) && r.actor().equals(event.actorUserId()) && r.params().equals(event.params()));
    }
}
