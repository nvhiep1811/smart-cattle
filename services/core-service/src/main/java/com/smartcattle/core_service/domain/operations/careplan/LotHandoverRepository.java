package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.HandoverItem;
import com.smartcattle.core_service.domain.operations.work.HandedOverWork;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lot handovers (bàn giao lô) and what became of each task; the work module asks it who a task was moved from. */
@Repository
@RequiredArgsConstructor
class LotHandoverRepository implements HandedOverWork {
    private final JdbcTemplate jdbc;

    /** The handover's head. */
    record Head(UUID id, UUID farm, UUID lot, List<UUID> from, List<UUID> to, LocalDate fromDate, boolean moveOverdue,
            String reason, UUID actor) { }

    void insert(Head h, int moved, int kept, int shared, int left) {
        jdbc.update("""
                INSERT INTO lot_handovers(id,farm_id,production_batch_id,from_members,to_members,from_date,overdue_policy,reason,
                    moved,kept,shared,left_for_owner,created_by) VALUES (?,?,?,?::uuid[],?::uuid[],?,?,?,?,?,?,?,?)
                """, h.id(), h.farm(), h.lot(), h.from().toArray(UUID[]::new), h.to().toArray(UUID[]::new), h.fromDate(), h.moveOverdue() ? "MOVE" : "KEEP",
                h.reason(), moved, kept, shared, left, h.actor());
    }

    void item(UUID handover, UUID farm, HandoverItem i, long version) {
        jdbc.update("""
                INSERT INTO lot_handover_items(id,handover_id,farm_id,work_task_id,from_membership,to_membership,outcome,task_version)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), handover, farm, i.taskId(), i.fromMembershipId(), i.toMembershipId(), i.outcome(), version);
    }

    @Override
    public Optional<Move> lastMove(UUID farm, UUID task) {
        return last(farm, task).filter(r -> "MOVED".equals(r.outcome())).map(r -> new Move(r.from(), r.to()));
    }

    @Override
    public void tookBack(UUID farm, UUID task, UUID from, UUID to, long version) {
        UUID handover = jdbc.queryForObject("""
                SELECT handover_id FROM lot_handover_items WHERE farm_id=? AND work_task_id=? ORDER BY recorded_at DESC LIMIT 1
                """, UUID.class, farm, task);
        jdbc.update("""
                INSERT INTO lot_handover_items(id,handover_id,farm_id,work_task_id,from_membership,to_membership,outcome,task_version)
                VALUES (?,?,?,?,?,?,'TAKEN_BACK',?)
                """, UUID.randomUUID(), handover, farm, task, from, to, version);
    }

    @Override
    public boolean tookBackAt(UUID farm, UUID task, UUID member, long version) {
        return member != null && last(farm, task)
                .filter(r -> "TAKEN_BACK".equals(r.outcome()) && member.equals(r.to()) && r.version() == version).isPresent();
    }

    private record Line(UUID from, UUID to, String outcome, long version) { }

    private Optional<Line> last(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT from_membership, to_membership, outcome, task_version FROM lot_handover_items
                WHERE farm_id=? AND work_task_id=? ORDER BY recorded_at DESC LIMIT 1
                """, (r, n) -> new Line(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3), r.getLong(4)),
                farm, task).stream().findFirst();
    }

}
