package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Resource authority stays with Work; this bean has no publication/service back-reference. */
@Repository
@RequiredArgsConstructor
public class WorkNotificationSourceRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    public record Recipient(UUID userId, UUID membershipId, String revision) { }

    @Override public Set<Code> codes() { return Set.of(Code.WORK_ASSIGNED, Code.WORK_COMPLETED, Code.WORK_REPLAN_REQUIRED); }

    public List<Recipient> recipients(UUID farm, UUID task, Code code, UUID actor) {
        if (!codes().contains(code) || ((code == Code.WORK_COMPLETED) != (actor != null))) return List.of();
        String predicate = switch (code) {
            case WORK_ASSIGNED -> "m.id=t.assigned_membership_id AND t.status='PLANNED'";
            case WORK_COMPLETED -> """
                    m.farm_role='FARM_OWNER' AND m.user_id<>? AND t.source_type='STANDALONE' AND t.status='COMPLETED'
                    AND EXISTS(SELECT 1 FROM farm_memberships executor WHERE executor.farm_id=t.farm_id
                        AND executor.user_id=? AND executor.farm_role='FIELD_WORKER' AND executor.status='ACTIVE')
                    AND EXISTS(SELECT 1 FROM operations_audit_logs a WHERE a.farm_id=t.farm_id
                        AND a.source_type='WORK_TASK' AND a.source_id=t.id AND a.action='COMPLETE' AND a.actor_id=?
                        AND CASE WHEN pg_input_is_valid(a.detail,'jsonb') THEN a.detail::jsonb #>> '{after,version}' END=t.version::text)
                    """;
            case WORK_REPLAN_REQUIRED -> "m.farm_role='FARM_OWNER' AND t.timing_state='REPLAN_REQUIRED' AND t.status IN ('PLANNED','IN_PROGRESS')";
            default -> throw new IllegalArgumentException("Unsupported work event");
        };
        String revision = code == Code.WORK_REPLAN_REQUIRED
                ? "t.scheduled_at::text||':'||coalesce(t.time_plan_version,0)::text" : "t.version::text";
        String sql = """
                SELECT m.user_id,m.id, %s AS revision FROM work_tasks t
                JOIN farms f ON f.id=t.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=t.farm_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled=true
                WHERE t.farm_id=? AND t.id=? AND %s
                """.formatted(revision, predicate);
        Object[] args = code == Code.WORK_COMPLETED ? new Object[]{farm, task, actor, actor, actor} : new Object[]{farm, task};
        return jdbc.query(sql, (row, index) -> new Recipient(row.getObject("user_id", UUID.class),
                row.getObject("id", UUID.class), row.getString("revision")), args);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        if (!event.params().isEmpty()) return false;
        return recipients(event.farmId(), event.resourceId(), event.code(), event.actorUserId()).stream()
                .anyMatch(r -> r.userId().equals(event.recipientUserId()) && r.membershipId().equals(event.recipientMembershipId())
                        && r.revision().equals(event.revision()));
    }
}
