package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.MemberPoints;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.PointLine;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The workers' points book (worker_points): lines are only ever added, a correction reverses an older line. */
@Repository
@RequiredArgsConstructor
class WorkerPointsRepository {
    private final JdbcTemplate jdbc;

    /** Work past its time, not handed in and not reported as impossible, that no late line was written for yet. */
    record Late(UUID farm, UUID task, UUID member, boolean urgent, LocalDate day) {}

    /**
     * Writes a line unless the work already has one of that kind (or, for plain readings, the worker already has one
     * for that cow that day). Returns the new line's id, or empty when nothing was written.
     */
    Optional<UUID> add(UUID farm, UUID member, UUID task, UUID cattle, String kind, int points, String reason, LocalDate day,
                       UUID reverses) {
        UUID id = UUID.randomUUID();
        int written = jdbc.update("""
                INSERT INTO worker_points(id,farm_id,membership_id,work_task_id,cattle_id,kind,points,reason,local_date,reverses_id)
                VALUES (?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, id, farm, member, task, cattle, kind, points, reason, day, reverses);
        return written == 1 ? Optional.of(id) : Optional.empty();
    }

    /** A late line charged for the work: who it was charged to, how much, and the day it counts for. */
    record Charge(UUID id, UUID member, int points, LocalDate day) {}

    Optional<Charge> lateCharge(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT id, membership_id, points, local_date FROM worker_points
                WHERE farm_id=? AND work_task_id=? AND kind IN ('LATE_URGENT','LATE_NORMAL')
                """, (r, n) -> new Charge(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getInt(3),
                r.getObject(4, LocalDate.class)), farm, task).stream().findFirst();
    }

    Optional<UUID> line(UUID farm, UUID task, String kind) {
        return jdbc.query("SELECT id FROM worker_points WHERE farm_id=? AND work_task_id=? AND kind=?",
                (r, n) -> r.getObject(1, UUID.class), farm, task, kind).stream().findFirst();
    }

    /** Count how many point lines of a given kind a worker has already received on a local day. */
    int countKindOnDay(UUID farm, UUID member, String kind, LocalDate day) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM worker_points WHERE farm_id=? AND membership_id=? AND kind=? AND local_date=?",
                Integer.class, farm, member, kind, day);
        return count == null ? 0 : count;
    }

    /**
     * A month's book: every active member who is not an owner (with no line, a zero), and anyone with a line; one
     * member only when asked.
     */
    List<MemberPoints> month(UUID farm, YearMonth month, UUID only) {
        LocalDate from = month.atDay(1), to = month.plusMonths(1).atDay(1);
        Map<UUID, String> names = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.id, COALESCE(NULLIF(u.display_name,''), u.username) FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND (m.id=? OR ?::uuid IS NULL)
                  AND ((m.status='ACTIVE' AND m.farm_role<>'FARM_OWNER')
                       OR EXISTS (SELECT 1 FROM worker_points p WHERE p.farm_id=m.farm_id AND p.membership_id=m.id
                                  AND p.local_date>=? AND p.local_date<?))
                ORDER BY 2
                """, r -> { names.put(r.getObject(1, UUID.class), r.getString(2)); }, farm, only, only, from, to);
        Map<UUID, List<PointLine>> lines = new LinkedHashMap<>();
        jdbc.query("""
                SELECT p.membership_id, p.id, p.kind, p.points, p.reason, p.work_task_id, t.title, c.code, p.local_date,
                       p.created_at, p.reverses_id, COALESCE(s.redo_due_at, t.due_at), s.handed_in_at, t.status, t.description
                FROM worker_points p
                JOIN work_tasks t ON t.farm_id=p.farm_id AND t.id=p.work_task_id
                LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                LEFT JOIN cattle c ON c.farm_id=p.farm_id AND c.id=p.cattle_id
                WHERE p.farm_id=? AND p.local_date>=? AND p.local_date<? AND (p.membership_id=? OR ?::uuid IS NULL)
                ORDER BY p.created_at DESC, p.id
                """, r -> {
                    lines.computeIfAbsent(r.getObject(1, UUID.class), k -> new ArrayList<>()).add(new PointLine(
                            r.getObject(2, UUID.class), r.getString(3), r.getInt(4), r.getString(5), r.getObject(6, UUID.class),
                            r.getString(7), r.getString(8), r.getObject(9, LocalDate.class), r.getTimestamp(10).toInstant(),
                            r.getObject(11, UUID.class), r.getObject(12, LocalDateTime.class),
                            r.getObject(13, LocalDateTime.class), r.getString(14), r.getString(15)));
                }, farm, from, to, only, only);
        return names.entrySet().stream().map(e -> {
            List<PointLine> mine = lines.getOrDefault(e.getKey(), List.of());
            return new MemberPoints(e.getKey(), e.getValue(), mine.stream().mapToInt(PointLine::points).sum(), mine);
        }).toList();
    }

    /** Urgent readings sent before this time and still waiting for the owner's decision, on every farm. */
    List<UUID[]> urgentWaiting(LocalDateTime before, int limit) {
        return jdbc.query("""
                SELECT r.farm_id, r.work_task_id FROM work_task_readings r
                JOIN work_task_specs s ON s.farm_id=r.farm_id AND s.work_task_id=r.work_task_id
                WHERE r.urgency='URGENT' AND r.choice IS NOT NULL AND s.review_state='SUBMITTED' AND s.handed_in_at < ?
                ORDER BY s.handed_in_at LIMIT ?
                """, (r, n) -> new UUID[] {r.getObject(1, UUID.class), r.getObject(2, UUID.class)}, before, limit);
    }

    /**
     * Work late at now on every farm: assigned, still open, its due time (or the owner's new one after a return) past,
     * not reported as impossible and not done on the worker's own. Only work created once the book exists (V170), so
     * nothing older is counted against anyone. Urgent: a re-check or URGENT priority.
     */
    /**
     * A sale ticket's Cân & giao bò still not done once the buyer's day is over (the buyer did not come), not excused
     * yet: farm and task. Its time is the buyer's, so the worker is never charged for it being late.
     */
    List<UUID[]> buyerLate(LocalDateTime now, int limit) {
        return jdbc.query("""
                SELECT t.farm_id, t.id FROM sale_plans p
                JOIN work_tasks t ON t.farm_id=p.farm_id AND t.id=p.weigh_task_id
                JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE p.status IN ('PLANNED','PARTIALLY_SOLD') AND t.status IN ('PLANNED','IN_PROGRESS')
                  AND s.review_state NOT IN ('SUBMITTED','ACCEPTED') AND s.late_excused_at IS NULL
                  AND t.scheduled_at::date < ?::date
                ORDER BY t.scheduled_at LIMIT ?
                """, (r, n) -> new UUID[] {r.getObject(1, UUID.class), r.getObject(2, UUID.class)}, now, limit);
    }

    /**
     * The one late rule (spec 2026-11-29-trang-thai-viec-design): work with someone on it, past its end (the redo deadline
     * of work sent back) at the moment judged, not reported as impossible, not excused, not done on one's own, not a sale
     * weighing, and no late line yet. The scan, a late hand-in and a lot handover all ask it.
     */
    private static final String LATE = """
            SELECT t.farm_id, t.id, t.assigned_membership_id,
                   (t.priority='URGENT' OR EXISTS (SELECT 1 FROM reading_rechecks r WHERE r.farm_id=t.farm_id AND r.work_task_id=t.id)),
                   COALESCE(s.redo_due_at, t.due_at)::date
            FROM work_tasks t
            LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
            WHERE t.assigned_membership_id IS NOT NULL
              AND COALESCE(s.redo_due_at, t.due_at) < ?
              AND s.blocked_at IS NULL AND s.late_excused_at IS NULL
              AND t.created_at >= (SELECT installed_on FROM flyway_schema_history WHERE version='170')
              AND NOT EXISTS (SELECT 1 FROM work_task_review_events e WHERE e.farm_id=t.farm_id AND e.work_task_id=t.id
                              AND e.event='SELF_REPORT')
              AND NOT EXISTS (SELECT 1 FROM worker_points p WHERE p.work_task_id=t.id AND p.kind IN ('LATE_URGENT','LATE_NORMAL'))
              AND NOT EXISTS (SELECT 1 FROM sale_plans sp WHERE sp.farm_id=t.farm_id AND sp.weigh_task_id=t.id)
            """;

    private static Late late(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Late(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class), r.getBoolean(4),
                r.getObject(5, LocalDate.class));
    }

    /** The scan: open work (not handed in) late now, the most overdue first. */
    List<Late> late(LocalDateTime now, int limit) {
        return jdbc.query(LATE + """
                  AND t.status IN ('PLANNED','IN_PROGRESS') AND COALESCE(s.review_state,'OPEN') NOT IN ('SUBMITTED','ACCEPTED')
                ORDER BY COALESCE(s.redo_due_at, t.due_at) LIMIT ?
                """, (r, n) -> late(r), now, limit);
    }

    /** One task judged at a moment (handed in, or handed over): late then, and not charged yet. */
    Optional<Late> lateAt(UUID farm, UUID task, LocalDateTime at) {
        return jdbc.query(LATE + " AND t.farm_id=? AND t.id=?", (r, n) -> late(r), at, farm, task).stream().findFirst();
    }
}
