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
