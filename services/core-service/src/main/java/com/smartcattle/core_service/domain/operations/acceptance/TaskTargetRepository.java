package com.smartcattle.core_service.domain.operations.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Target;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** The cows a task covers and what was recorded for each (work_task_targets). */
@Repository
@RequiredArgsConstructor
public class TaskTargetRepository {
    private static final TypeReference<List<Submitted>> SUBMITTED = new TypeReference<>() { };
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private final RowMapper<Target> target = (r, n) -> new Target(r.getObject("cattle_id", UUID.class), r.getString("code"),
            r.getInt("position"), read(r.getString("results")), r.getString("skipped"),
            r.getObject("done_at", LocalDateTime.class), r.getBigDecimal("last_weight"), r.getBigDecimal("last_temp"),
            r.getObject("barn_id", UUID.class), r.getString("barn_name"), r.getBoolean("ok"), r.getObject("readings_task_id", UUID.class),
            r.getString("note"), r.getObject("boarded_at", LocalDateTime.class));

    /** In order, each with its last weigh-in (else intake weight), its last recorded temperature and its barn now. */
    public List<Target> list(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT t.cattle_id, c.code, t.position, t.results, t.skipped, t.done_at, t.ok, t.readings_task_id, t.note, t.boarded_at,
                    COALESCE((SELECT g.weight_kg FROM growth_records g WHERE g.farm_id=t.farm_id AND g.cattle_id=t.cattle_id
                              ORDER BY g.measured_at DESC LIMIT 1),
                             (SELECT i.initial_weight_kg FROM cattle_intake_records i WHERE i.farm_id=t.farm_id AND i.cattle_id=t.cattle_id
                              ORDER BY i.created_at DESC LIMIT 1)) AS last_weight,
                    (SELECT h.temperature FROM health_records h WHERE h.farm_id=t.farm_id AND h.cattle_id=t.cattle_id
                       AND h.temperature IS NOT NULL ORDER BY h.observed_at DESC LIMIT 1) AS last_temp,
                    c.barn_id, b.name AS barn_name
                FROM work_task_targets t JOIN cattle c ON c.farm_id=t.farm_id AND c.id=t.cattle_id
                LEFT JOIN barns b ON b.farm_id=c.farm_id AND b.id=c.barn_id
                WHERE t.farm_id=? AND t.work_task_id=? ORDER BY t.position
                """, target, farm, task);
    }

    public boolean anyDone(UUID farm, UUID task) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND done_at IS NOT NULL)",
                Boolean.class, farm, task));
    }

    /** Replaces the list; the caller checked nothing was recorded yet. */
    public void replace(UUID farm, UUID task, List<UUID> cattle) {
        jdbc.update("DELETE FROM work_task_targets WHERE farm_id=? AND work_task_id=?", farm, task);
        for (int i = 0; i < cattle.size(); i++)
            jdbc.update("INSERT INTO work_task_targets(farm_id,work_task_id,cattle_id,position) VALUES (?,?,?,?)",
                    farm, task, cattle.get(i), i);
    }

    /** Of these, the ones active in the farm. */
    public int activeCount(UUID farm, List<UUID> cattle) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=? AND status='ACTIVE' AND deleted_at IS NULL AND id = ANY(?)",
                Integer.class, farm, cattle.toArray(UUID[]::new));
    }

    /** True when the task is a lot's plan work: its cows are the lot's (Cả lô), not named ones. */
    public boolean ofLot(UUID farm, UUID task) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_task_specs WHERE farm_id=? AND work_task_id=? AND production_batch_id IS NOT NULL)",
                Boolean.class, farm, task));
    }

    /**
     * The list follows these cows (the lot's now): cows not on it are added after the others, cows no longer among them
     * go unless already recorded (kept as what was done).
     */
    public void follow(UUID farm, UUID task, List<UUID> cattle) {
        UUID[] now = cattle.toArray(UUID[]::new);
        jdbc.update("DELETE FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND done_at IS NULL AND NOT (cattle_id = ANY(?))",
                farm, task, now);
        jdbc.update("""
                INSERT INTO work_task_targets(farm_id,work_task_id,cattle_id,position)
                SELECT ?, ?, c.id, COALESCE((SELECT max(position) FROM work_task_targets WHERE farm_id=? AND work_task_id=?), -1) + c.n
                FROM unnest(?::uuid[]) WITH ORDINALITY AS c(id, n)
                WHERE NOT EXISTS (SELECT 1 FROM work_task_targets t WHERE t.farm_id=? AND t.work_task_id=? AND t.cattle_id=c.id)
                """, farm, task, farm, task, now, farm, task);
    }

    /** Where a task's cows come from when nobody named them: its lot's active cattle, or its case's cow. */
    public List<UUID> scopeCattle(UUID farm, UUID task) {
        return jdbc.queryForList("""
                SELECT c.id FROM work_task_specs s
                JOIN cattle c ON c.farm_id=s.farm_id AND c.status='ACTIVE' AND c.deleted_at IS NULL
                    AND (c.production_batch_id=s.production_batch_id
                         OR c.id=(SELECT hc.cattle_id FROM health_cases hc WHERE hc.farm_id=s.farm_id AND hc.id=s.case_id))
                WHERE s.farm_id=? AND s.work_task_id=?
                  -- A cow held back from this dose (being treated) gets it later as tiêm bù, not on this work.
                  AND NOT EXISTS (SELECT 1 FROM vaccine_deferrals d WHERE d.farm_id=s.farm_id AND d.cattle_id=c.id
                      AND d.production_batch_id=s.production_batch_id AND d.missed_on=s.plan_date AND d.slot=s.plan_slot)
                ORDER BY c.barn_id NULLS LAST, c.code
                """, UUID.class, farm, task);
    }

    /** Whether the row was recorded already; empty when the cow is not on the task. Locks the row. */
    public Optional<Boolean> lockDone(UUID farm, UUID task, UUID cattle) {
        return jdbc.query("SELECT done_at IS NOT NULL FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND cattle_id=? FOR UPDATE",
                (r, n) -> r.getBoolean(1), farm, task, cattle).stream().findFirst();
    }

    /** Whether the cow was skipped (a cow skipped takes no photo). */
    public boolean skipped(UUID farm, UUID task, UUID cattle) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT skipped IS NOT NULL FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND cattle_id=?",
                Boolean.class, farm, task, cattle));
    }

    public void record(UUID farm, UUID task, UUID cattle, List<Submitted> results, String skipped, UUID actor, LocalDateTime at) {
        jdbc.update("""
                UPDATE work_task_targets SET results=?::jsonb, skipped=?, done_by=?, done_at=?
                WHERE farm_id=? AND work_task_id=? AND cattle_id=?
                """, write(results), skipped, actor, at, farm, task, cattle);
    }

    /** A cow looked over (Ổn) or skipped with why, on a Cập nhật thông số or Kiểm tra đàn. */
    public void mark(UUID farm, UUID task, UUID cattle, boolean ok, String skipped, String note, UUID actor, LocalDateTime at) {
        jdbc.update("""
                UPDATE work_task_targets SET ok=?, skipped=?, note=?, done_by=?, done_at=?
                WHERE farm_id=? AND work_task_id=? AND cattle_id=?
                """, ok, skipped, note, actor, at, farm, task, cattle);
    }

    /** A cow's Cập nhật thông số, its readings ticket, done as part of this work. */
    public void linkReadings(UUID farm, UUID task, UUID cattle, UUID readings, UUID actor, LocalDateTime at) {
        jdbc.update("""
                UPDATE work_task_targets SET readings_task_id=?, done_by=?, done_at=?
                WHERE farm_id=? AND work_task_id=? AND cattle_id=? AND done_at IS NULL
                """, readings, actor, at, farm, task, cattle);
    }

    /** A sale run: the cow whose readings were fine went on the truck at that time. Only for its readings' row. */
    public void board(UUID farm, UUID task, UUID cattle, UUID readings, LocalDateTime at) {
        jdbc.update("""
                UPDATE work_task_targets t SET boarded_at=?
                FROM work_task_specs s
                WHERE s.farm_id=t.farm_id AND s.work_task_id=t.work_task_id AND s.task_type='sell'
                  AND t.farm_id=? AND t.work_task_id=? AND t.cattle_id=? AND t.readings_task_id=?
                """, at, farm, task, cattle, readings);
    }

    /** A readings ticket of a cow that went on a sale run's truck: decided with the delivery, never on its own. */
    public boolean boardedTicket(UUID farm, UUID readings) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM work_task_targets WHERE farm_id=? AND readings_task_id=? AND boarded_at IS NOT NULL)
                """, Boolean.class, farm, readings));
    }

    /** A sale run done again (Làm lại): the cows on the truck and those skipped are to do again; returns their tickets. */
    public List<UUID> reopenForRedo(UUID farm, UUID task) {
        var tickets = jdbc.query("""
                SELECT readings_task_id FROM work_task_targets
                WHERE farm_id=? AND work_task_id=? AND boarded_at IS NOT NULL AND readings_task_id IS NOT NULL
                ORDER BY position
                """, (r, n) -> r.getObject(1, UUID.class), farm, task);
        jdbc.update("""
                UPDATE work_task_targets SET boarded_at=NULL, readings_task_id=NULL, ok=false, skipped=NULL, note=NULL,
                    results='[]'::jsonb, done_by=NULL, done_at=NULL
                WHERE farm_id=? AND work_task_id=? AND done_at IS NOT NULL AND (boarded_at IS NOT NULL OR skipped IS NOT NULL)
                """, farm, task);
        return tickets;
    }

    /** A sale run called off: its cows are no longer on a truck, so their readings go the usual way. */
    public void unboard(UUID farm, UUID task) {
        jdbc.update("UPDATE work_task_targets SET boarded_at=NULL WHERE farm_id=? AND work_task_id=? AND boarded_at IS NOT NULL",
                farm, task);
    }

    /** A cow that left (sold another way) leaves the work, unless it was already done on it. */
    public void dropUndone(UUID farm, UUID task, UUID cattle) {
        jdbc.update("DELETE FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND cattle_id=? AND done_at IS NULL",
                farm, task, cattle);
    }

    /** How many cows the work lists, and how many are done. */
    public int[] progress(UUID farm, UUID task) {
        return jdbc.queryForObject("SELECT count(*), count(*) FILTER (WHERE done_at IS NOT NULL) FROM work_task_targets WHERE farm_id=? AND work_task_id=?",
                (r, n) -> new int[] {r.getInt(1), r.getInt(2)}, farm, task);
    }

    /** The cows not found when the herd was looked over, with what was said: "SC-1 (đã bán?)". */
    public List<String> notFound(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT c.code, t.note FROM work_task_targets t JOIN cattle c ON c.farm_id=t.farm_id AND c.id=t.cattle_id
                WHERE t.farm_id=? AND t.work_task_id=? AND t.skipped='NOT_FOUND' ORDER BY t.position
                """, (r, n) -> r.getString(1) + (r.getString(2) == null ? "" : " (" + r.getString(2) + ")"), farm, task);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Target results are not serialisable", e);
        }
    }

    private List<Submitted> read(String value) {
        try {
            return json.readValue(value, SUBMITTED);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored target results are unreadable", e);
        }
    }
}
