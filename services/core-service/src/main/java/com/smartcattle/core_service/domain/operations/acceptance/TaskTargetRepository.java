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
            r.getObject("done_at", LocalDateTime.class), r.getBigDecimal("last_weight"), r.getBigDecimal("last_temp"));

    /** In order, each with its last weigh-in (else intake weight) and its last recorded temperature. */
    public List<Target> list(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT t.cattle_id, c.code, t.position, t.results, t.skipped, t.done_at,
                    COALESCE((SELECT g.weight_kg FROM growth_records g WHERE g.farm_id=t.farm_id AND g.cattle_id=t.cattle_id
                              ORDER BY g.measured_at DESC LIMIT 1),
                             (SELECT i.initial_weight_kg FROM cattle_intake_records i WHERE i.farm_id=t.farm_id AND i.cattle_id=t.cattle_id
                              ORDER BY i.created_at DESC LIMIT 1)) AS last_weight,
                    (SELECT h.temperature FROM health_records h WHERE h.farm_id=t.farm_id AND h.cattle_id=t.cattle_id
                       AND h.temperature IS NOT NULL ORDER BY h.observed_at DESC LIMIT 1) AS last_temp
                FROM work_task_targets t JOIN cattle c ON c.farm_id=t.farm_id AND c.id=t.cattle_id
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

    /** Where a task's cows come from when nobody named them: its lot's active cattle, or its case's cow. */
    public List<UUID> scopeCattle(UUID farm, UUID task) {
        return jdbc.queryForList("""
                SELECT c.id FROM work_task_specs s
                JOIN cattle c ON c.farm_id=s.farm_id AND c.status='ACTIVE' AND c.deleted_at IS NULL
                    AND (c.production_batch_id=s.production_batch_id
                         OR c.id=(SELECT hc.cattle_id FROM health_cases hc WHERE hc.farm_id=s.farm_id AND hc.id=s.case_id))
                WHERE s.farm_id=? AND s.work_task_id=? ORDER BY c.barn_id NULLS LAST, c.code
                """, UUID.class, farm, task);
    }

    /** Whether the row was recorded already; empty when the cow is not on the task. Locks the row. */
    public Optional<Boolean> lockDone(UUID farm, UUID task, UUID cattle) {
        return jdbc.query("SELECT done_at IS NOT NULL FROM work_task_targets WHERE farm_id=? AND work_task_id=? AND cattle_id=? FOR UPDATE",
                (r, n) -> r.getBoolean(1), farm, task, cattle).stream().findFirst();
    }

    public void record(UUID farm, UUID task, UUID cattle, List<Submitted> results, String skipped, UUID actor, LocalDateTime at) {
        jdbc.update("""
                UPDATE work_task_targets SET results=?::jsonb, skipped=?, done_by=?, done_at=?
                WHERE farm_id=? AND work_task_id=? AND cattle_id=?
                """, write(results), skipped, actor, at, farm, task, cattle);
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
