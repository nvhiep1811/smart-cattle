package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.support.SupportTicketPolicy;
import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;

import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.SenderRole;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.ActorRole;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.AdminFilter;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CloseReason;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Event;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.EventType;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.MemberRole;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Stats;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SupportTicketRepository {
    private static final String SUMMARY_COLUMNS = "t.id,t.farm_id,t.created_by,t.title,t.category,t.priority,t.status,"
            + "t.assigned_admin_id,t.created_at,t.updated_at,t.version,latest.last_message_by,latest.last_message_at,"
            + "t.resolved_at,t.closed_at,t.close_reason,t.rating,"
            + "(SELECT COALESCE(NULLIF(btrim(u.display_name),''),u.username) FROM users u WHERE u.id=t.created_by) AS created_by_name,"
            + "(SELECT m.farm_role FROM farm_memberships m WHERE m.farm_id=t.farm_id AND m.user_id=t.created_by) AS created_by_role,"
            // Lifecycle times live in the audit log (detail carries fromStatus/toStatus since V31).
            + "(SELECT min(a.created_at) FROM support_ticket_audit_logs a WHERE a.ticket_id=t.id AND a.action='CHANGE_STATUS'"
            + " AND a.detail->>'fromStatus'='OPEN' AND a.detail->>'toStatus'='IN_PROGRESS') AS accepted_at,"
            + "reopen.reopen_count,reopen.last_reopened_at,"
            + "EXISTS(SELECT 1 FROM farm_memberships fm JOIN owner_plan_terms opt ON opt.owner_user_id=fm.user_id"
            + " WHERE fm.farm_id=t.farm_id AND fm.farm_role='FARM_OWNER' AND fm.status='ACTIVE'"
            + " AND (tstzrange(opt.effective_at, LEAST(opt.expires_at, opt.converted_at), '[)') @> CURRENT_TIMESTAMP"
            + " OR (opt.price_vnd>0 AND opt.expires_at<=CURRENT_TIMESTAMP"
            + " AND (opt.converted_at IS NULL OR opt.converted_at>=opt.expires_at)"
            + " AND CURRENT_TIMESTAMP < opt.expires_at + interval '7 days'))"
            + " AND opt.policy_snapshot->'capabilities' @> '[\"SUPPORT_PRIORITY\"]'::jsonb) AS plan_priority";
    private static final String TICKET_FROM = " FROM support_tickets t JOIN farms f ON f.id=t.farm_id LEFT JOIN LATERAL ("
            + "SELECT CASE WHEN sender_user_id=t.created_by THEN 'MEMBER' ELSE 'ADMIN' END AS last_message_by,"
            + " created_at AS last_message_at FROM support_ticket_messages WHERE ticket_id=t.id"
            + " ORDER BY sequence DESC LIMIT 1) latest ON true"
            // A member reopen ("Chưa ổn") is RESOLVED -> IN_PROGRESS by the creator; an admin reopening does not count.
            + " LEFT JOIN LATERAL (SELECT count(*) AS reopen_count,max(a.created_at) AS last_reopened_at"
            + " FROM support_ticket_audit_logs a WHERE a.ticket_id=t.id AND a.action='CHANGE_STATUS' AND a.actor_id=t.created_by"
            + " AND a.detail->>'fromStatus'='RESOLVED' AND a.detail->>'toStatus'='IN_PROGRESS') reopen ON true";
    private static final String DETAIL_COLUMNS = ",t.content,t.rating_comment";
    private final JdbcTemplate jdbc;
    private final SupportTicketPolicy policy;

    public Optional<UUID> findEnabledCreatorId(UUID ticketId) {
        return jdbc.query("""
                SELECT u.id FROM support_tickets t JOIN users u ON u.id=t.created_by
                WHERE t.id=? AND u.enabled=true
                """, (rs, row) -> rs.getObject(1, UUID.class), ticketId).stream().findFirst();
    }

    public Detail create(UUID farm, UUID creator, CreateRequest request) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority)
                VALUES (?,?,?,?,?,?,?)
                """, id, farm, creator, request.title(), request.content(), request.category().name(), request.priority().name());
        jdbc.update("""
                INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action)
                VALUES (?,?,?,?,'CREATE')
                """, UUID.randomUUID(), id, farm, creator);
        return findMine(farm, creator, id).orElseThrow(SupportTicketNotFoundException::new);
    }

    public Optional<Detail> findMine(UUID farm, UUID creator, UUID id) {
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + DETAIL_COLUMNS + TICKET_FROM + " WHERE t.id=? AND t.farm_id=? AND t.created_by=?",
                this::detail, id, farm, creator).stream().findFirst();
    }

    public Optional<Detail> findAdmin(UUID id) {
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + DETAIL_COLUMNS + TICKET_FROM + " WHERE t.id=?",
                this::detail, id).stream().findFirst();
    }

    public List<Summary> listMine(UUID farm, UUID creator, Status status, int size, long offset) {
        return list(filters(farm, creator, status), " ORDER BY t.updated_at DESC,t.id DESC LIMIT ? OFFSET ?", size, offset);
    }

    public long countMine(UUID farm, UUID creator, Status status) {
        return count(filters(farm, creator, status));
    }

    public List<Summary> listAdmin(AdminFilter filter, int size, long offset) {
        return list(adminFilters(filter),
                " ORDER BY CASE WHEN t.status IN ('OPEN','IN_PROGRESS') AND ("
                + "EXISTS(SELECT 1 FROM farm_memberships fm JOIN owner_plan_terms opt ON opt.owner_user_id=fm.user_id"
                + " WHERE fm.farm_id=t.farm_id AND fm.farm_role='FARM_OWNER' AND fm.status='ACTIVE'"
                + " AND (tstzrange(opt.effective_at, LEAST(opt.expires_at, opt.converted_at), '[)') @> CURRENT_TIMESTAMP"
                + " OR (opt.price_vnd>0 AND opt.expires_at<=CURRENT_TIMESTAMP"
                + " AND (opt.converted_at IS NULL OR opt.converted_at>=opt.expires_at)"
                + " AND CURRENT_TIMESTAMP < opt.expires_at + interval '7 days'))"
                + " AND opt.policy_snapshot->'capabilities' @> '[\"SUPPORT_PRIORITY\"]'::jsonb)"
                + ") THEN 1 ELSE 0 END DESC, t.updated_at DESC,t.id DESC LIMIT ? OFFSET ?",
                size, offset);
    }

    public long countAdmin(AdminFilter filter) {
        return count(adminFilters(filter));
    }

    private record Filter(String sql, List<Object> parameters) { }

    private Filter filters(UUID farm, UUID creator, Status status) {
        StringBuilder sql = new StringBuilder(" WHERE true");
        List<Object> parameters = new ArrayList<>();
        if (farm != null) { sql.append(" AND t.farm_id=?"); parameters.add(farm); }
        if (creator != null) { sql.append(" AND t.created_by=?"); parameters.add(creator); }
        if (status != null) { sql.append(" AND t.status=?"); parameters.add(status.name()); }
        return new Filter(sql.toString(), parameters);
    }

    private Filter adminFilters(AdminFilter admin) {
        Filter base = filters(admin.farmId(), null, admin.status());
        StringBuilder sql = new StringBuilder(base.sql());
        List<Object> parameters = new ArrayList<>(base.parameters());
        if (admin.closeReason() != null) { sql.append(" AND t.close_reason=?"); parameters.add(admin.closeReason().name()); }
        if (admin.closedFrom() != null) { sql.append(" AND t.closed_at>=?"); parameters.add(Timestamp.from(admin.closedFrom())); }
        if (admin.closedTo() != null) { sql.append(" AND t.closed_at<?"); parameters.add(Timestamp.from(admin.closedTo())); }
        String query = admin.query() == null ? "" : admin.query().strip();
        if (query.startsWith("#")) query = query.substring(1).strip();
        if (!query.isEmpty()) {
            // Title or farm name contains the text; or the ticket code (id without dashes) starts with it.
            String literal = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            sql.append(" AND (t.title ILIKE ? OR f.name ILIKE ? OR replace(t.id::text,'-','') LIKE ?)");
            parameters.add("%" + literal + "%");
            parameters.add("%" + literal + "%");
            parameters.add(literal.toLowerCase(java.util.Locale.ROOT) + "%");
        }
        return new Filter(sql.toString(), parameters);
    }

    private List<Summary> list(Filter filter, String orderClause, int size, long offset) {
        List<Object> parameters = new ArrayList<>(filter.parameters());
        parameters.add(size);
        parameters.add(offset);
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + TICKET_FROM + filter.sql() + orderClause,
                this::summary, parameters.toArray());
    }

    private long count(Filter filter) {
        return jdbc.queryForObject("SELECT count(*) FROM support_tickets t JOIN farms f ON f.id=t.farm_id" + filter.sql(),
                Long.class, filter.parameters().toArray());
    }

    private Summary summary(ResultSet row, int number) throws SQLException {
        Status status = Status.valueOf(row.getString("status"));
        Instant resolvedAt = instant(row, "resolved_at");
        return new Summary(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("created_by", UUID.class), row.getString("title"), Category.valueOf(row.getString("category")),
                Priority.valueOf(row.getString("priority")), status,
                row.getObject("assigned_admin_id", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getLong("version"),
                row.getString("last_message_by") == null ? null : SenderRole.valueOf(row.getString("last_message_by")),
                instant(row, "last_message_at"), resolvedAt, autoCloseAt(status, resolvedAt), instant(row, "closed_at"),
                row.getString("close_reason") == null ? null : CloseReason.valueOf(row.getString("close_reason")),
                row.getString("created_by_name"),
                row.getString("created_by_role") == null ? null : MemberRole.valueOf(row.getString("created_by_role")),
                row.getObject("rating", Integer.class), instant(row, "accepted_at"),
                row.getInt("reopen_count"), instant(row, "last_reopened_at"),
                row.getBoolean("plan_priority"));
    }

    private Detail detail(ResultSet row, int number) throws SQLException {
        Summary summary = summary(row, number);
        return new Detail(summary.id(), summary.farmId(), summary.createdBy(), summary.title(), row.getString("content"),
                summary.category(), summary.priority(), summary.status(), summary.assignedAdminId(),
                summary.createdAt(), summary.updatedAt(), summary.version(), summary.lastMessageBy(), summary.lastMessageAt(),
                summary.resolvedAt(), summary.autoCloseAt(), summary.closedAt(), summary.closeReason(),
                summary.rating(), row.getString("rating_comment"),
                summary.createdByName(), summary.createdByRole(),
                summary.acceptedAt(), summary.reopenCount(), summary.lastReopenedAt(), List.of(), summary.planPriority());
    }

    /** Closed tickets, optionally for one farm and a closed-at window [from, to). */
    public Stats stats(UUID farm, Instant from, Instant to) {
        StringBuilder sql = new StringBuilder("""
                SELECT count(*) AS closed_count, avg(rating) AS avg_rating,
                       round(avg(extract(epoch FROM closed_at - created_at)) / 60) AS avg_minutes,
                       count(*) FILTER (WHERE close_reason='MEMBER_ACCEPTED') AS member_accepted,
                       count(*) FILTER (WHERE close_reason='AUTO') AS auto_closed,
                       count(*) FILTER (WHERE close_reason='ADMIN') AS admin_closed
                FROM support_tickets WHERE status='CLOSED'""");
        List<Object> parameters = new ArrayList<>();
        if (farm != null) { sql.append(" AND farm_id=?"); parameters.add(farm); }
        if (from != null) { sql.append(" AND closed_at>=?"); parameters.add(Timestamp.from(from)); }
        if (to != null) { sql.append(" AND closed_at<?"); parameters.add(Timestamp.from(to)); }
        return jdbc.queryForObject(sql.toString(), (row, number) -> {
            java.math.BigDecimal rating = row.getBigDecimal("avg_rating");
            java.math.BigDecimal minutes = row.getBigDecimal("avg_minutes");
            java.util.Map<CloseReason, Long> byReason = new java.util.EnumMap<>(CloseReason.class);
            byReason.put(CloseReason.MEMBER_ACCEPTED, row.getLong("member_accepted"));
            byReason.put(CloseReason.AUTO, row.getLong("auto_closed"));
            byReason.put(CloseReason.ADMIN, row.getLong("admin_closed"));
            return new Stats(row.getLong("closed_count"),
                    rating == null ? null : rating.setScale(1, java.math.RoundingMode.HALF_UP).doubleValue(),
                    minutes == null ? null : minutes.longValue(), byReason);
        }, parameters.toArray());
    }

    /** Status changes of one ticket in order; the reopen text is the creator's "reopen:" message at that moment. */
    public List<Event> events(UUID ticket) {
        return jdbc.query("""
                SELECT a.action, a.actor_id, a.created_at, a.detail->>'fromStatus' AS from_status,
                       a.detail->>'toStatus' AS to_status, t.created_by, t.close_reason,
                       (SELECT m.content FROM support_ticket_messages m
                        WHERE m.ticket_id=a.ticket_id AND m.sender_user_id=a.actor_id AND m.command_key LIKE 'reopen:%'
                          AND m.created_at<=a.created_at ORDER BY m.sequence DESC LIMIT 1) AS reopen_reason
                FROM support_ticket_audit_logs a JOIN support_tickets t ON t.id=a.ticket_id
                WHERE a.ticket_id=? AND a.action IN ('CHANGE_STATUS','AUTO_CLOSE')
                ORDER BY a.to_version
                """, (row, number) -> {
            UUID actor = row.getObject("actor_id", UUID.class);
            UUID creator = row.getObject("created_by", UUID.class);
            ActorRole role = actor == null ? ActorRole.SYSTEM : actor.equals(creator) ? ActorRole.MEMBER : ActorRole.ADMIN;
            String from = row.getString("from_status");
            String to = row.getString("to_status");
            CloseReason closeReason = row.getString("close_reason") == null ? null : CloseReason.valueOf(row.getString("close_reason"));
            EventType type;
            if ("AUTO_CLOSE".equals(row.getString("action"))) type = EventType.AUTO_CLOSED;
            else if ("CLOSED".equals(to)) type = EventType.CLOSED;
            else if ("RESOLVED".equals(to)) type = EventType.RESOLVED;
            else if ("RESOLVED".equals(from)) type = EventType.REOPENED;
            else type = EventType.ACCEPTED;
            return new Event(type, row.getTimestamp("created_at").toInstant(), actor, role,
                    type == EventType.REOPENED && role == ActorRole.MEMBER ? row.getString("reopen_reason") : null,
                    type == EventType.CLOSED || type == EventType.AUTO_CLOSED ? closeReason : null);
        }, ticket);
    }

    private Instant autoCloseAt(Status status, Instant resolvedAt) {
        return status == Status.RESOLVED && resolvedAt != null ? resolvedAt.plus(policy.autoCloseAfter()) : null;
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp timestamp = row.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** Active = still counted against the member's open-ticket limit. */
    public long countActive(UUID farm, UUID creator) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM support_tickets
                WHERE farm_id=? AND created_by=? AND status IN ('OPEN','IN_PROGRESS','RESOLVED')
                """, Long.class, farm, creator);
    }

    /** Tickets created since local midnight in the policy zone, using the database clock. */
    public long countCreatedToday(UUID farm, UUID creator) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM support_tickets
                WHERE farm_id=? AND created_by=?
                  AND created_at >= (date_trunc('day', now() AT TIME ZONE ?) AT TIME ZONE ?)
                """, Long.class, farm, creator, policy.zone(), policy.zone());
    }

    public Instant nextLocalMidnight() {
        return jdbc.queryForObject("SELECT (date_trunc('day', now() AT TIME ZONE ?) + interval '1 day') AT TIME ZONE ?",
                Timestamp.class, policy.zone(), policy.zone()).toInstant();
    }
}
