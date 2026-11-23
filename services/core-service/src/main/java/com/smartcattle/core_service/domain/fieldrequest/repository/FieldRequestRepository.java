package com.smartcattle.core_service.domain.fieldrequest.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CattleRef;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CreateRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Decision;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Filter;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Status;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Type;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Urgency;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FieldRequestRepository {
    private final JdbcTemplate jdbc;

    private static final String SELECT = """
            SELECT r.*, COALESCE(NULLIF(u.display_name, ''), u.username) AS requester_name, b.name AS to_barn_name
            FROM field_requests r
            JOIN users u ON u.id = r.requested_by
            LEFT JOIN barns b ON b.farm_id = r.farm_id AND b.id = r.to_barn_id
            """;

    /** Active cattle of this farm with their current barn, in request order; fewer rows means an invalid id. */
    public List<CattleRef> activeCattle(UUID farm, List<UUID> ids) {
        List<CattleRef> rows = jdbc.query("""
                SELECT c.id, c.code, c.barn_id, b.name AS barn_name FROM cattle c
                LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
                WHERE c.farm_id = ? AND c.id = ANY(?::uuid[]) AND c.deleted_at IS NULL AND c.status = 'ACTIVE'
                """, (rs, n) -> new CattleRef(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getObject("barn_id", UUID.class), rs.getString("barn_name")), farm, ids.toArray(UUID[]::new));
        return ids.stream().flatMap(id -> rows.stream().filter(r -> r.cattleId().equals(id))).toList();
    }

    public boolean activeBarn(UUID farm, UUID barn) {
        Boolean found = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM barns WHERE farm_id = ? AND id = ? AND status = 'ACTIVE')",
                Boolean.class, farm, barn);
        return Boolean.TRUE.equals(found);
    }

    public void insert(UUID id, UUID farm, UUID user, UUID membership, CreateRequest r, List<CattleRef> cattle) {
        jdbc.update("""
                INSERT INTO field_requests(id, farm_id, requested_by, requester_membership_id, request_type, urgency, reason,
                    to_barn_id, already_moved_at, supply_name, supply_quantity, supply_unit)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, farm, user, membership, r.type().name(), r.urgency().name(), r.reason().strip(), r.toBarnId(),
                r.alreadyMovedAt(), r.supplyName() == null ? null : r.supplyName().strip(), r.supplyQuantity(),
                r.supplyUnit() == null ? null : r.supplyUnit().strip());
        for (CattleRef c : cattle) {
            jdbc.update("INSERT INTO field_request_cattle(field_request_id, farm_id, cattle_id, from_barn_id) VALUES (?,?,?,?)",
                    id, farm, c.cattleId(), c.fromBarnId());
        }
    }

    public FieldRequestView get(UUID farm, UUID id) {
        return find(farm, id, false);
    }

    /** Row lock for decisions; the caller already holds the farm lock from FarmCommandGuard. */
    public FieldRequestView lock(UUID farm, UUID id) {
        return find(farm, id, true);
    }

    private FieldRequestView find(UUID farm, UUID id, boolean lock) {
        if (lock) jdbc.query("SELECT id FROM field_requests WHERE farm_id = ? AND id = ? FOR UPDATE", (rs, n) -> 1, farm, id);
        List<FieldRequestView> rows = jdbc.query(SELECT + " WHERE r.farm_id = ? AND r.id = ?", this::map, farm, id);
        if (rows.isEmpty()) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Field request not found");
        return withCattle(rows).getFirst();
    }

    public List<FieldRequestView> list(UUID farm, Filter f, UUID requester, int page, int size) {
        List<Object> args = new ArrayList<>();
        String where = where(farm, f, requester, args);
        args.add(size);
        args.add((long) page * size);
        return withCattle(jdbc.query(SELECT + where + " ORDER BY r.created_at DESC, r.id DESC LIMIT ? OFFSET ?",
                this::map, args.toArray()));
    }

    public long count(UUID farm, Filter f, UUID requester) {
        List<Object> args = new ArrayList<>();
        Long total = jdbc.queryForObject("SELECT count(*) FROM field_requests r" + where(farm, f, requester, args),
                Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    private static String where(UUID farm, Filter f, UUID requester, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE r.farm_id = ?");
        args.add(farm);
        if (requester != null) { where.append(" AND r.requested_by = ?"); args.add(requester); }
        if (f.status() != null) { where.append(" AND r.status = ?"); args.add(f.status().name()); }
        if (f.type() != null) { where.append(" AND r.request_type = ?"); args.add(f.type().name()); }
        return where.toString();
    }

    public void decide(UUID farm, UUID id, long expectedVersion, Status status, Decision decision, String note,
                       UUID actor, UUID workTask, LocalDateTime recordedMovedAt) {
        int changed = jdbc.update("""
                UPDATE field_requests SET status = ?, decision = COALESCE(decision, ?), decision_note = COALESCE(?, decision_note),
                    decided_by = COALESCE(decided_by, ?), decided_at = COALESCE(decided_at, clock_timestamp()),
                    work_task_id = COALESCE(?, work_task_id), recorded_moved_at = ?,
                    updated_at = clock_timestamp(), version = version + 1
                WHERE farm_id = ? AND id = ? AND version = ?
                """, status.name(), decision.name(), note, actor, workTask, recordedMovedAt, farm, id, expectedVersion);
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Field request changed; reload and try again");
    }

    /** The assigned request a work task carries out, locked, with its version. */
    public java.util.Optional<long[]> assignedByTask(UUID farm, UUID task, java.util.function.Consumer<UUID> id) {
        var rows = jdbc.query("SELECT id, version FROM field_requests WHERE farm_id = ? AND work_task_id = ? AND status = 'ASSIGNED' FOR UPDATE",
                (rs, n) -> { id.accept(rs.getObject(1, UUID.class)); return new long[] {rs.getLong(2)}; }, farm, task);
        return rows.stream().findFirst();
    }

    public LocalDateTime taskCompletedAt(UUID farm, UUID task) {
        List<Timestamp> rows = jdbc.query("SELECT completed_at FROM work_tasks WHERE farm_id = ? AND id = ? AND status = 'COMPLETED'",
                (rs, n) -> rs.getTimestamp(1), farm, task);
        return rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toLocalDateTime();
    }

    /** Caller holds the farm and request locks. Assignment evidence remains immutable. */
    public void closeAssigned(UUID farm, UUID id, long expectedVersion, UUID actor, String reason) {
        int changed = jdbc.update("""
                UPDATE field_requests r SET status='CANCELLED', close_reason=?, closed_by=?,
                    closed_at=clock_timestamp(), updated_at=clock_timestamp(), version=version+1
                WHERE r.farm_id=? AND r.id=? AND r.version=? AND r.status='ASSIGNED'
                    AND EXISTS(SELECT 1 FROM work_tasks t WHERE t.farm_id=r.farm_id
                        AND t.id=r.work_task_id AND t.status='CANCELLED')
                """, reason, actor, farm, id, expectedVersion);
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT,
                "Only an assigned request with cancelled work can be closed; reload and try again");
    }

    private List<FieldRequestView> withCattle(List<FieldRequestView> rows) {
        if (rows.isEmpty()) return rows;
        UUID[] ids = rows.stream().map(FieldRequestView::id).toArray(UUID[]::new);
        record Link(UUID request, CattleRef cattle) { }
        List<Link> links = jdbc.query("""
                SELECT l.field_request_id, l.cattle_id, c.code, l.from_barn_id, b.name AS barn_name
                FROM field_request_cattle l JOIN cattle c ON c.id = l.cattle_id
                LEFT JOIN barns b ON b.farm_id = l.farm_id AND b.id = l.from_barn_id
                WHERE l.field_request_id = ANY(?::uuid[]) ORDER BY c.code
                """, (rs, n) -> new Link(rs.getObject("field_request_id", UUID.class), new CattleRef(rs.getObject("cattle_id", UUID.class),
                rs.getString("code"), rs.getObject("from_barn_id", UUID.class), rs.getString("barn_name"))), (Object) ids);
        return rows.stream().map(r -> new FieldRequestView(r.id(), r.farmId(), r.type(), r.status(), r.urgency(), r.reason(),
                r.requestedBy(), r.requesterMembershipId(), r.requesterName(),
                links.stream().filter(l -> l.request().equals(r.id())).map(Link::cattle).toList(),
                r.toBarnId(), r.toBarnName(), r.alreadyMovedAt(), r.supplyName(), r.supplyQuantity(), r.supplyUnit(),
                r.decision(), r.decisionNote(), r.decidedBy(), r.decidedAt(), r.workTaskId(), r.recordedMovedAt(),
                r.createdAt(), r.updatedAt(), r.version(), r.closeReason(), r.closedBy(), r.closedAt())).toList();
    }

    private FieldRequestView map(ResultSet rs, int n) throws SQLException {
        String decision = rs.getString("decision");
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        Timestamp closedAt = rs.getTimestamp("closed_at");
        return new FieldRequestView(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                Type.valueOf(rs.getString("request_type")), Status.valueOf(rs.getString("status")),
                Urgency.valueOf(rs.getString("urgency")), rs.getString("reason"), rs.getObject("requested_by", UUID.class),
                rs.getObject("requester_membership_id", UUID.class), rs.getString("requester_name"), List.of(),
                rs.getObject("to_barn_id", UUID.class), rs.getString("to_barn_name"), local(rs, "already_moved_at"),
                rs.getString("supply_name"), rs.getBigDecimal("supply_quantity"), rs.getString("supply_unit"),
                decision == null ? null : Decision.valueOf(decision), rs.getString("decision_note"),
                rs.getObject("decided_by", UUID.class), decidedAt == null ? null : decidedAt.toInstant(),
                rs.getObject("work_task_id", UUID.class), local(rs, "recorded_moved_at"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(), rs.getLong("version"),
                rs.getString("close_reason"), rs.getObject("closed_by", UUID.class), closedAt == null ? null : closedAt.toInstant());
    }

    private static LocalDateTime local(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
