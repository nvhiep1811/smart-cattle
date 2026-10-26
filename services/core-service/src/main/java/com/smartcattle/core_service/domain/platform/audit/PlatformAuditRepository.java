package com.smartcattle.core_service.domain.platform.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformAuditRepository {
    private final JdbcTemplate jdbc;
    private static final String EVENTS = """
            WITH events AS (
                SELECT id, 'FARM_STATUS' AS source, farm_id AS target_id, actor_id,
                       'CHANGE_STATUS' AS action, created_at FROM farm_status_audit_logs
                UNION ALL
                SELECT id, 'SERVICE_PLAN' AS source, plan_id AS target_id, actor_id,
                       action, created_at FROM service_plan_audit_logs
                UNION ALL
                SELECT id, 'SUPPORT_TICKET' AS source, ticket_id AS target_id, actor_id,
                       action, created_at FROM support_ticket_audit_logs
                UNION ALL
                SELECT id, 'USER_STATUS' AS source, user_id AS target_id, actor_id,
                       'CHANGE_STATUS' AS action, created_at FROM user_status_audit_logs
                UNION ALL
                SELECT o.id, 'SUBSCRIPTION_ORDER' AS source, o.id AS target_id, o.actor_id,
                       'ORDER_PREPARED' AS action, o.created_at FROM subscription_orders o
                UNION ALL
                SELECT e.id, 'PAYMENT_EVENT' AS source, e.id AS target_id, NULL::uuid AS actor_id,
                       'WEBHOOK_RECEIVED' AS action, e.received_at AS created_at
                FROM subscription_payment_events e
                UNION ALL
                SELECT s.id, 'PAYMENT_APPLIED' AS source, s.subscription_order_id AS target_id, NULL::uuid AS actor_id,
                       'SETTLEMENT_APPLIED' AS action, s.applied_at AS created_at
                FROM subscription_payment_settlements s
                WHERE s.status='APPLIED' AND s.applied_at IS NOT NULL
                UNION ALL
                SELECT c.id, 'SUBSCRIPTION_CHANGE' AS source, c.id AS target_id, NULL::uuid AS actor_id,
                       'CHANGE_SCHEDULED' AS action, c.created_at
                FROM farm_subscription_changes c
                UNION ALL
                SELECT c.id, 'SUBSCRIPTION_CHANGE_APPLIED' AS source, c.id AS target_id,
                       NULL::uuid AS actor_id,
                       'CHANGE_APPLIED' AS action, c.applied_at AS created_at
                FROM farm_subscription_changes c
                WHERE c.status='APPLIED' AND c.applied_at IS NOT NULL
                UNION ALL
                SELECT c.id, 'SUBSCRIPTION_CANCELLATION' AS source, c.id AS target_id, c.requested_by AS actor_id,
                       'CANCELLATION_REQUESTED' AS action, c.requested_at AS created_at
                FROM farm_subscription_cancellations c
                UNION ALL
                SELECT c.id, 'SUBSCRIPTION_CANCELLATION_RESOLVED' AS source, c.id AS target_id,
                       NULL::uuid AS actor_id,
                       CASE WHEN c.status='APPLIED' THEN 'CANCELLATION_APPLIED'
                            ELSE 'CANCELLATION_SUPERSEDED' END AS action, c.resolved_at AS created_at
                FROM farm_subscription_cancellations c
                WHERE c.status IN ('APPLIED','SUPERSEDED') AND c.resolved_at IS NOT NULL
                UNION ALL
                SELECT e.id, 'AGENT_ACTION' AS source, e.proposal_id AS target_id,
                       CASE WHEN e.event_type IN ('EXPIRE','EXEC_EXPIRE') THEN NULL::uuid
                            ELSE e.actor_id END AS actor_id,
                       e.event_type AS action, e.created_at
                FROM agent_action_proposal_events e
            )
            """;

    public List<PlatformAuditView> list(String source, UUID targetId, UUID actorId, int size, long offset) {
        var filter = filter(source, targetId, actorId);
        List<Object> parameters = new ArrayList<>(filter.parameters());
        parameters.add(size);
        parameters.add(offset);
        return jdbc.query(EVENTS + "SELECT id,source,target_id,actor_id,action,created_at FROM events"
                        + filter.sql() + " ORDER BY created_at DESC, source ASC, id ASC LIMIT ? OFFSET ?",
                (rs, row) -> new PlatformAuditView(rs.getObject("id", UUID.class), rs.getString("source"),
                        rs.getObject("target_id", UUID.class), rs.getObject("actor_id", UUID.class),
                        rs.getString("action"), rs.getTimestamp("created_at").toInstant()), parameters.toArray());
    }

    public long count(String source, UUID targetId, UUID actorId) {
        var filter = filter(source, targetId, actorId);
        return jdbc.queryForObject(EVENTS + "SELECT count(*) FROM events" + filter.sql(), Long.class,
                filter.parameters().toArray());
    }

    private Filter filter(String source, UUID targetId, UUID actorId) {
        StringBuilder sql = new StringBuilder(" WHERE 1=1");
        List<Object> parameters = new ArrayList<>();
        if (source != null && !source.isEmpty()) {
            sql.append(" AND source=?");
            parameters.add(source);
        }
        if (targetId != null) {
            sql.append(" AND target_id=?");
            parameters.add(targetId);
        }
        if (actorId != null) {
            sql.append(" AND actor_id=?");
            parameters.add(actorId);
        }
        return new Filter(sql.toString(), List.copyOf(parameters));
    }

    private record Filter(String sql, List<Object> parameters) { }
}
