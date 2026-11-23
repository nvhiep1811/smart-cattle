package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SupportTicketNotificationRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    public record Recipient(UUID farmId, UUID userId, UUID membershipId, String revision) { }

    @Override public Set<Code> codes() { return Set.of(Code.SUPPORT_REPLY, Code.SUPPORT_STATUS_CHANGED, Code.SUPPORT_AUTO_CLOSED); }

    public List<Recipient> recipients(UUID ticket, UUID actor, Code code) {
        if (!codes().contains(code) || ((code == Code.SUPPORT_AUTO_CLOSED) != (actor == null))) return List.of();
        String action = switch (code) {
            case SUPPORT_REPLY -> "REPLY";
            case SUPPORT_STATUS_CHANGED -> "CHANGE_STATUS";
            case SUPPORT_AUTO_CLOSED -> "AUTO_CLOSE";
            default -> throw new IllegalArgumentException("Unsupported support event");
        };
        return jdbc.query("""
                SELECT t.farm_id,m.user_id,m.id,t.version::text AS revision
                FROM support_tickets t
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.user_id=t.created_by AND m.status='ACTIVE'
                JOIN users u ON u.id=t.created_by AND u.enabled=true
                JOIN support_ticket_audit_logs a ON a.ticket_id=t.id AND a.farm_id=t.farm_id AND a.to_version=t.version
                WHERE t.id=? AND (?::uuid IS NULL OR t.created_by<>?::uuid)
                  AND a.action=? AND a.actor_id IS NOT DISTINCT FROM ?::uuid
                  AND (?<> 'AUTO_CLOSE' OR (t.status='CLOSED' AND t.close_reason='AUTO'))
                """, (row, index) -> new Recipient(row.getObject("farm_id", UUID.class), row.getObject("user_id", UUID.class),
                row.getObject("id", UUID.class), row.getString("revision")), ticket, actor, actor, action, actor, action);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        if (!event.params().isEmpty()) return false;
        return recipients(event.resourceId(), event.actorUserId(), event.code()).stream()
                .anyMatch(r -> r.farmId().equals(event.farmId()) && r.userId().equals(event.recipientUserId())
                        && r.membershipId().equals(event.recipientMembershipId()) && r.revision().equals(event.revision()));
    }
}
