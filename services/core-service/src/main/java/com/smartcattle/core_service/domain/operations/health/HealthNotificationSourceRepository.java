package com.smartcattle.core_service.domain.operations.health;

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

@Repository
@RequiredArgsConstructor
public class HealthNotificationSourceRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    public record Recipient(UUID userId, UUID membershipId, String revision, String severity) { }
    @Override public Set<Code> codes() { return Set.of(Code.HEALTH_RECORDED); }

    public List<Recipient> recipients(UUID farm, UUID record) {
        return jdbc.query("""
                SELECT m.user_id,m.id,h.record_version::text AS revision,h.severity
                FROM health_records h JOIN farms f ON f.id=h.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=h.farm_id AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                WHERE h.farm_id=? AND h.id=? AND h.record_status='ACTIVE'
                """, (row, index) -> new Recipient(row.getObject("user_id", UUID.class), row.getObject("id", UUID.class),
                row.getString("revision"), row.getString("severity")), farm, record);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        if (event.code() != Code.HEALTH_RECORDED || event.actorUserId() != null) return false;
        return recipients(event.farmId(), event.resourceId()).stream().anyMatch(r -> r.userId().equals(event.recipientUserId())
                && r.membershipId().equals(event.recipientMembershipId()) && r.revision().equals(event.revision())
                && event.params().equals(Map.of("severity", r.severity())));
    }
}
