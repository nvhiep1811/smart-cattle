package com.smartcattle.core_service.domain.operations.healthcase;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class TreatmentPlanRepository {
    private static final TypeReference<List<Task>> TASKS = new TypeReference<>() { };
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    /** A case's plan: its days from start, its tasks with doses for this cow. */
    record Plan(UUID id, UUID caseId, UUID cattleId, String name, String disease, LocalDate start, int lengthDays,
            List<Task> tasks) {}

    /** A work task handed out from a case's plan. */
    record Link(String slot, UUID task, UUID member, String assignee, String status) {}

    /** The case and plan item a work task was handed out from. */
    record Origin(UUID caseId, UUID cattleId, LocalDate date, String slot) {}

    /** The cow's last weighing, for doses by weight. */
    Optional<BigDecimal> lastWeight(UUID farm, UUID cattle) {
        return jdbc.query("SELECT weight_kg FROM growth_records WHERE farm_id=? AND cattle_id=? ORDER BY measured_at DESC LIMIT 1",
                (r, n) -> r.getBigDecimal(1), farm, cattle).stream().findFirst();
    }

    /** A work task of the case's plan not yet done. */
    record Unfinished(UUID id, long version, String status) {}

    List<Unfinished> unfinished(UUID farm, UUID caseId) {
        return jdbc.query("""
                SELECT t.id, t.version, t.status FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                WHERE s.farm_id=? AND s.case_id=? AND t.status IN ('PLANNED','IN_PROGRESS')
                """, (r, n) -> new Unfinished(r.getObject(1, UUID.class), r.getLong(2), r.getString(3)), farm, caseId);
    }

    /** A new round, or the case closed, ends the plan in force. */
    void end(UUID farm, UUID caseId) {
        jdbc.update("UPDATE cattle_treatment_plans SET ended_at=now() WHERE farm_id=? AND case_id=? AND ended_at IS NULL", farm, caseId);
    }

    void insert(UUID farm, UUID caseId, UUID cattle, UUID template, String name, String disease, boolean contagious,
            LocalDate start, int lengthDays, int assessDay, BigDecimal weight, List<Task> tasks, UUID actor) {
        jdbc.update("""
                INSERT INTO cattle_treatment_plans(id,farm_id,case_id,cattle_id,template_id,template_name,disease,contagious,
                    start_date,length_days,assess_day,weight_kg,tasks,applied_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?)
                """, UUID.randomUUID(), farm, caseId, cattle, template, name, disease, contagious, start, lengthDays, assessDay,
                weight, write(tasks), actor);
    }

    /** The case's plan in force, if its days cover the date. */
    Optional<Plan> covering(UUID farm, UUID caseId, LocalDate date) {
        return jdbc.query("""
                SELECT * FROM cattle_treatment_plans
                WHERE farm_id=? AND case_id=? AND ended_at IS NULL AND start_date <= ? AND start_date + length_days > ?
                """, (r, n) -> new Plan(r.getObject("id", UUID.class), r.getObject("case_id", UUID.class),
                r.getObject("cattle_id", UUID.class), r.getString("template_name"), r.getString("disease"),
                r.getObject("start_date", LocalDate.class), r.getInt("length_days"), read(r.getString("tasks"))),
                farm, caseId, date, date).stream().findFirst();
    }

    /** The open cases whose plan in force covers the date. */
    List<UUID> treatedOn(UUID farm, LocalDate date) {
        return jdbc.queryForList("""
                SELECT pl.case_id FROM cattle_treatment_plans pl JOIN health_cases hc ON hc.farm_id=pl.farm_id AND hc.id=pl.case_id
                WHERE pl.farm_id=? AND pl.ended_at IS NULL AND hc.status <> 'CLOSED' AND pl.start_date <= ? AND pl.start_date + pl.length_days > ?
                """, UUID.class, farm, date, date);
    }

    /** The barn the cow stands in, for who looks after it. */
    Optional<UUID> barnOf(UUID farm, UUID cattle) {
        return jdbc.query("SELECT barn_id FROM cattle WHERE farm_id=? AND id=?", (r, n) -> r.getObject(1, UUID.class), farm, cattle)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** Work tasks handed out from the case's plan on a date (cancelled ones give their item back). */
    List<Link> links(UUID farm, UUID caseId, LocalDate date) {
        return jdbc.query("""
                SELECT s.plan_slot, t.id, t.assigned_membership_id, t.status,
                    COALESCE(NULLIF(m.farm_display_name,''), NULLIF(u.display_name,''), u.username) AS assignee
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                LEFT JOIN farm_memberships m ON m.id=t.assigned_membership_id
                LEFT JOIN users u ON u.id=m.user_id
                WHERE s.farm_id=? AND s.case_id=? AND s.plan_date=? AND t.status <> 'CANCELLED'
                """, (r, n) -> new Link(r.getString(1), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
                r.getString(5), r.getString(4)), farm, caseId, date);
    }

    Optional<Origin> origin(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT s.case_id, hc.cattle_id, s.plan_date, s.plan_slot FROM work_task_specs s
                JOIN health_cases hc ON hc.farm_id=s.farm_id AND hc.id=s.case_id
                WHERE s.farm_id=? AND s.work_task_id=? AND s.case_id IS NOT NULL
                """, (r, n) -> new Origin(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                r.getObject(3, LocalDate.class), r.getString(4)), farm, task).stream().findFirst();
    }

    Optional<String> medicationName(UUID farm, UUID id) {
        return jdbc.query("SELECT name FROM medications WHERE farm_id=? AND id=?", (r, n) -> r.getString(1), farm, id).stream().findFirst();
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Treatment plan is not serialisable", e);
        }
    }

    private List<Task> read(String value) {
        try {
            return json.readValue(value, TASKS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored treatment plan is unreadable", e);
        }
    }
}
