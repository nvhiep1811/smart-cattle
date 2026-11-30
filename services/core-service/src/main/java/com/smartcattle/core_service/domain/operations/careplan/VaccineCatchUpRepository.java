package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUp;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Doses of a lot's vaccine that sick cows missed (vaccine_deferrals), and the cows of a lot being handled now. */
@Repository
@RequiredArgsConstructor
public class VaccineCatchUpRepository {
    private final JdbcTemplate jdbc;

    /** A cow of the lot whose case is open; atBarn when it stands in one of the lot's barns (not pulled out to isolation). */
    public record Held(UUID cattleId, String code, UUID caseId, boolean atBarn) {}

    public List<Held> held(UUID farm, UUID batch) {
        return jdbc.query("""
                SELECT c.id, c.code, hc.id AS case_id, (pb.barn_id IS NULL OR EXISTS(SELECT 1 FROM lot_barns lb WHERE lb.farm_id=c.farm_id AND lb.production_batch_id=pb.id AND lb.barn_id=c.barn_id)) AS at_barn
                FROM cattle c
                JOIN production_batches pb ON pb.farm_id = c.farm_id AND pb.id = c.production_batch_id
                JOIN health_cases hc ON hc.farm_id = c.farm_id AND hc.cattle_id = c.id AND hc.status <> 'CLOSED'
                WHERE c.farm_id = ? AND c.production_batch_id = ? AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                ORDER BY c.code
                """, (r, n) -> new Held(r.getObject("id", UUID.class), r.getString("code"), r.getObject("case_id", UUID.class),
                r.getBoolean("at_barn")), farm, batch);
    }

    /** The lot's dose of that day is kept for each held cow, once. */
    public void hold(UUID farm, UUID batch, LocalDate day, String slot, String title, UUID medication, BigDecimal quantity,
            String unit, List<Held> cows) {
        for (Held h : cows)
            jdbc.update("""
                    INSERT INTO vaccine_deferrals(id, farm_id, cattle_id, production_batch_id, case_id, missed_on, slot, title,
                        medication_id, quantity, unit)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (farm_id, cattle_id, production_batch_id, missed_on, slot) DO NOTHING
                    """, UUID.randomUUID(), farm, h.cattleId(), batch, h.caseId(), day, slot, title, medication, quantity, unit);
    }

    /** The case closed well: its held doses fall due from that day. */
    public void due(UUID farm, UUID caseId, LocalDate from) {
        jdbc.update("UPDATE vaccine_deferrals SET status = 'DUE', due_from = ? WHERE farm_id = ? AND case_id = ? AND status = 'HELD'",
                from, farm, caseId);
    }

    /** The cow is gone: what it has not been given is dropped. */
    public void drop(UUID farm, UUID caseId) {
        jdbc.update("""
                UPDATE vaccine_deferrals SET status = 'DROPPED', due_from = NULL
                WHERE farm_id = ? AND case_id = ? AND status <> 'DROPPED' AND work_task_id IS NULL
                """, farm, caseId);
    }

    private static final String ROWS = """
            SELECT d.*, c.code, pb.name AS lot_name, b.name AS barn_name, m.name AS item_name,
                CASE WHEN t.status = 'CANCELLED' THEN NULL ELSE d.work_task_id END AS live_task,
                CASE WHEN t.status = 'CANCELLED' THEN NULL ELSE t.assigned_membership_id END AS assignee,
                CASE WHEN t.status = 'CANCELLED' THEN NULL ELSE t.status END AS task_status
            FROM vaccine_deferrals d
            JOIN cattle c ON c.farm_id = d.farm_id AND c.id = d.cattle_id
            JOIN production_batches pb ON pb.farm_id = d.farm_id AND pb.id = d.production_batch_id
            LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
            LEFT JOIN medications m ON m.id = d.medication_id
            LEFT JOIN work_tasks t ON t.farm_id = d.farm_id AND t.id = d.work_task_id
            """;

    private static final RowMapper<CatchUp> ROW = (r, n) -> new CatchUp(r.getObject("id", UUID.class),
            r.getObject("cattle_id", UUID.class), r.getString("code"), r.getString("lot_name"), r.getString("barn_name"),
            r.getString("title"), r.getString("item_name"), r.getBigDecimal("quantity"), r.getString("unit"),
            r.getObject("missed_on", LocalDate.class), r.getObject("due_from", LocalDate.class), r.getObject("live_task", UUID.class),
            r.getObject("assignee", UUID.class), r.getString("task_status"));

    /**
     * Doses due by the date of active cows that are well now (no open case), not yet given: waiting to be handed out
     * (no task, or its task cancelled) or handed out and not done.
     */
    public List<CatchUp> due(UUID farm, LocalDate date) {
        return jdbc.query(ROWS + """
                WHERE d.farm_id = ? AND d.status = 'DUE' AND d.due_from <= ? AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM health_cases o WHERE o.farm_id = c.farm_id AND o.cattle_id = c.id AND o.status <> 'CLOSED')
                  AND (t.id IS NULL OR t.status NOT IN ('COMPLETED'))
                ORDER BY d.title, d.due_from, c.code
                """, ROW, farm, date);
    }

    public List<CatchUp> rows(UUID farm, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        var args = new ArrayList<Object>(List.of(farm));
        args.addAll(ids);
        return jdbc.query(ROWS + " WHERE d.farm_id = ? AND d.id IN (" + String.join(",", ids.stream().map(i -> "?").toList())
                + ") ORDER BY c.code", ROW, args.toArray());
    }

    /** Caller holds the farm lock. */
    public void assign(UUID farm, List<UUID> ids, UUID task) {
        for (UUID id : ids)
            jdbc.update("UPDATE vaccine_deferrals SET work_task_id = ? WHERE farm_id = ? AND id = ?", task, farm, id);
    }

    /** What doses still to give need of a medicine: held ones (no day yet) and due ones (from their day). */
    public record Pending(UUID medicationId, BigDecimal quantity, LocalDate dueFrom) {}

    public List<Pending> pending(UUID farm) {
        return jdbc.query("""
                SELECT d.medication_id, d.quantity, d.due_from FROM vaccine_deferrals d
                JOIN cattle c ON c.farm_id = d.farm_id AND c.id = d.cattle_id AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                LEFT JOIN work_tasks t ON t.farm_id = d.farm_id AND t.id = d.work_task_id
                WHERE d.farm_id = ? AND d.status IN ('HELD', 'DUE') AND d.medication_id IS NOT NULL AND d.quantity IS NOT NULL
                  AND (t.id IS NULL OR t.status = 'CANCELLED')
                """, (r, n) -> new Pending(r.getObject(1, UUID.class), r.getBigDecimal(2), r.getObject(3, LocalDate.class)), farm);
    }
}
