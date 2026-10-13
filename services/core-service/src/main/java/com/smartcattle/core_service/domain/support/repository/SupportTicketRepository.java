package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;

import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.SenderRole;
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
            + "t.assigned_admin_id,t.created_at,t.updated_at,t.version,latest.last_message_by,latest.last_message_at";
    private static final String TICKET_FROM = " FROM support_tickets t LEFT JOIN LATERAL ("
            + "SELECT CASE WHEN sender_user_id=t.created_by THEN 'MEMBER' ELSE 'ADMIN' END AS last_message_by,"
            + " created_at AS last_message_at FROM support_ticket_messages WHERE ticket_id=t.id"
            + " ORDER BY sequence DESC LIMIT 1) latest ON true";
    private final JdbcTemplate jdbc;

    public String findEligibleCreatorEmail(UUID ticketId) {
        return jdbc.query("""
                SELECT u.email FROM support_tickets t JOIN users u ON u.id=t.created_by
                WHERE t.id=? AND u.enabled=true AND u.email_verified=true
                """, (rs, row) -> rs.getString(1), ticketId).stream().findFirst().orElse(null);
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
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + ",t.content" + TICKET_FROM + " WHERE t.id=? AND t.farm_id=? AND t.created_by=?",
                this::detail, id, farm, creator).stream().findFirst();
    }

    public Optional<Detail> findAdmin(UUID id) {
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + ",t.content" + TICKET_FROM + " WHERE t.id=?",
                this::detail, id).stream().findFirst();
    }

    public List<Summary> listMine(UUID farm, UUID creator, Status status, int size, long offset) {
        return list(filters(farm, creator, status), size, offset);
    }

    public long countMine(UUID farm, UUID creator, Status status) {
        return count(filters(farm, creator, status));
    }

    public List<Summary> listAdmin(UUID farm, Status status, int size, long offset) {
        return list(filters(farm, null, status), size, offset);
    }

    public long countAdmin(UUID farm, Status status) {
        return count(filters(farm, null, status));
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

    private List<Summary> list(Filter filter, int size, long offset) {
        List<Object> parameters = new ArrayList<>(filter.parameters());
        parameters.add(size);
        parameters.add(offset);
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + TICKET_FROM + filter.sql()
                + " ORDER BY t.updated_at DESC,t.id DESC LIMIT ? OFFSET ?", this::summary, parameters.toArray());
    }

    private long count(Filter filter) {
        return jdbc.queryForObject("SELECT count(*) FROM support_tickets t" + filter.sql(), Long.class, filter.parameters().toArray());
    }

    private Summary summary(ResultSet row, int number) throws SQLException {
        return new Summary(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("created_by", UUID.class), row.getString("title"), Category.valueOf(row.getString("category")),
                Priority.valueOf(row.getString("priority")), Status.valueOf(row.getString("status")),
                row.getObject("assigned_admin_id", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getLong("version"),
                row.getString("last_message_by") == null ? null : SenderRole.valueOf(row.getString("last_message_by")),
                lastMessageAt(row));
    }

    private Detail detail(ResultSet row, int number) throws SQLException {
        Summary summary = summary(row, number);
        return new Detail(summary.id(), summary.farmId(), summary.createdBy(), summary.title(), row.getString("content"),
                summary.category(), summary.priority(), summary.status(), summary.assignedAdminId(),
                summary.createdAt(), summary.updatedAt(), summary.version(), summary.lastMessageBy(), summary.lastMessageAt());
    }

    private Instant lastMessageAt(ResultSet row) throws SQLException {
        Timestamp timestamp = row.getTimestamp("last_message_at");
        return timestamp == null ? null : timestamp.toInstant();
    }
}
