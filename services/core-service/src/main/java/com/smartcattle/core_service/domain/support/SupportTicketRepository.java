package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.domain.support.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Summary;
import java.sql.ResultSet;
import java.sql.SQLException;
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
    private static final String SUMMARY_COLUMNS = "id,farm_id,created_by,title,category,priority,status,assigned_admin_id,created_at,updated_at,version";
    private final JdbcTemplate jdbc;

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
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + ",content FROM support_tickets WHERE id=? AND farm_id=? AND created_by=?",
                this::detail, id, farm, creator).stream().findFirst();
    }

    public Optional<Detail> findAdmin(UUID id) {
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + ",content FROM support_tickets WHERE id=?",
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
        if (farm != null) { sql.append(" AND farm_id=?"); parameters.add(farm); }
        if (creator != null) { sql.append(" AND created_by=?"); parameters.add(creator); }
        if (status != null) { sql.append(" AND status=?"); parameters.add(status.name()); }
        return new Filter(sql.toString(), parameters);
    }

    private List<Summary> list(Filter filter, int size, long offset) {
        List<Object> parameters = new ArrayList<>(filter.parameters());
        parameters.add(size);
        parameters.add(offset);
        return jdbc.query("SELECT " + SUMMARY_COLUMNS + " FROM support_tickets" + filter.sql()
                + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", this::summary, parameters.toArray());
    }

    private long count(Filter filter) {
        return jdbc.queryForObject("SELECT count(*) FROM support_tickets" + filter.sql(), Long.class, filter.parameters().toArray());
    }

    private Summary summary(ResultSet row, int number) throws SQLException {
        return new Summary(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("created_by", UUID.class), row.getString("title"), Category.valueOf(row.getString("category")),
                Priority.valueOf(row.getString("priority")), Status.valueOf(row.getString("status")),
                row.getObject("assigned_admin_id", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getLong("version"));
    }

    private Detail detail(ResultSet row, int number) throws SQLException {
        Summary summary = summary(row, number);
        return new Detail(summary.id(), summary.farmId(), summary.createdBy(), summary.title(), row.getString("content"),
                summary.category(), summary.priority(), summary.status(), summary.assignedAdminId(),
                summary.createdAt(), summary.updatedAt(), summary.version());
    }
}
