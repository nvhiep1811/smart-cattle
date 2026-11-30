package com.smartcattle.core_service.domain.operations.careplan;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Phase;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Protocol;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Template;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TemplateRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class CarePlanRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private static final TypeReference<List<Phase>> PHASES = new TypeReference<>() { };
    private static final TypeReference<List<Task>> TASKS = new TypeReference<>() { };
    private static final TypeReference<Protocol> PROTOCOL = new TypeReference<>() { };

    private static final String TEMPLATES = """
            SELECT t.*, (SELECT count(*) FROM production_batch_care_plans p WHERE p.farm_id = t.farm_id
                AND p.template_id = t.id) AS lot_count
            FROM care_templates t
            """;

    private final RowMapper<Template> template = (r, n) -> new Template(r.getObject("id", UUID.class), r.getString("name"),
            r.getInt("length_days"), read(r, "phases", PHASES), read(r, "tasks", TASKS), r.getLong("lot_count"),
            r.getTimestamp("created_at").toInstant(), r.getObject("updated_by", UUID.class), r.getTimestamp("updated_at").toInstant(),
            r.getString("scope"), r.getString("protocol") == null ? null : read(r, "protocol", PROTOCOL), r.getString("breed"),
            r.getObject("forked_from", UUID.class));

    private static final String PLANS = """
            SELECT p.*, t.split_for_batch_id IS NOT DISTINCT FROM p.production_batch_id AND t.id IS NOT NULL AS own_method,
                pb.name AS lot_name
            FROM production_batch_care_plans p
            JOIN production_batches pb ON pb.farm_id = p.farm_id AND pb.id = p.production_batch_id
            LEFT JOIN care_templates t ON t.farm_id = p.farm_id AND t.id = p.template_id
            """;

    private final RowMapper<Plan> plan = (r, n) -> new Plan(r.getObject("production_batch_id", UUID.class),
            r.getObject("template_id", UUID.class), r.getString("template_name"), r.getInt("length_days"),
            r.getObject("start_date", LocalDate.class), read(r, "phases", PHASES), read(r, "tasks", TASKS),
            r.getObject("applied_by", UUID.class), r.getTimestamp("applied_at").toInstant(), r.getBoolean("own_method"),
            r.getString("template_name") + " · " + r.getString("lot_name"));

    /** The farm's templates of one scope (lot methods or treatment protocols), last edited first. */
    public List<Template> templates(UUID farm, String scope) {
        return jdbc.query(TEMPLATES + " WHERE t.farm_id=? AND t.scope=? ORDER BY t.updated_at DESC, t.id", template, farm, scope);
    }

    public Template template(UUID farm, UUID id) {
        return jdbc.query(TEMPLATES + " WHERE t.farm_id=? AND t.id=?", template, farm, id).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }

    public Template create(UUID farm, UUID actor, TemplateRequest r) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO care_templates(id,farm_id,name,length_days,phases,tasks,created_by,updated_by,scope,protocol,breed)
                VALUES (?,?,?,?,?::jsonb,?::jsonb,?,?,?,?::jsonb,?)
                """, id, farm, r.name().trim(), r.lengthDays(), write(r.phases()), write(r.tasks()), actor, actor, r.scopeOrLot(),
                r.protocol() == null ? null : write(r.protocol()), r.breedOrNull());
        return template(farm, id);
    }

    public Template replace(UUID farm, UUID id, UUID actor, TemplateRequest r) {
        int rows = jdbc.update("""
                UPDATE care_templates SET name=?,length_days=?,phases=?::jsonb,tasks=?::jsonb,protocol=?::jsonb,breed=?,updated_by=?,updated_at=now()
                WHERE farm_id=? AND id=? AND scope=?
                """, r.name().trim(), r.lengthDays(), write(r.phases()), write(r.tasks()), r.protocol() == null ? null : write(r.protocol()),
                r.breedOrNull(), actor, farm, id, r.scopeOrLot());
        if (rows == 0) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
        return template(farm, id);
    }

    public void delete(UUID farm, UUID id) {
        if (jdbc.update("DELETE FROM care_templates WHERE farm_id=? AND id=?", farm, id) == 0)
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }

    /** The farm's feed, counted in bags of a known weight. */
    public boolean feedInBags(UUID farm, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM feed_types WHERE farm_id=? AND id=? AND lower(unit)='bao' AND kg_per_unit > 0)",
                Boolean.class, farm, id));
    }

    public boolean medicationExists(UUID farm, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM medications WHERE farm_id=? AND id=?)", Boolean.class, farm, id));
    }

    /** Active animals of a lot now, in its barns: one watched in isolation is fed there, not from the lot's trough. */
    public int heads(UUID farm, UUID batch) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM cattle c JOIN production_batches pb ON pb.farm_id=c.farm_id AND pb.id=c.production_batch_id
                WHERE c.farm_id=? AND c.production_batch_id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL
                  AND (pb.barn_id IS NULL OR EXISTS(SELECT 1 FROM lot_barns lb WHERE lb.farm_id=c.farm_id AND lb.production_batch_id=pb.id AND lb.barn_id=c.barn_id))
                """, Integer.class, farm, batch);
        return n == null ? 0 : n;
    }

    public String lotName(UUID farm, UUID batch) {
        return jdbc.queryForObject("SELECT name FROM production_batches WHERE farm_id=? AND id=?", String.class, farm, batch);
    }

    public boolean batchExists(UUID farm, UUID batch) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND id=?)", Boolean.class, farm, batch));
    }

    /** Applies a copy of the template to the lot, replacing any plan it had. */
    public Plan apply(UUID farm, UUID batch, Template t, LocalDate start, UUID actor) {
        jdbc.update("""
                INSERT INTO production_batch_care_plans(production_batch_id,farm_id,template_id,template_name,length_days,
                    start_date,phases,tasks,applied_by,applied_at)
                VALUES (?,?,?,?,?,?,?::jsonb,?::jsonb,?,now())
                ON CONFLICT (production_batch_id) DO UPDATE SET template_id=EXCLUDED.template_id,
                    template_name=EXCLUDED.template_name, length_days=EXCLUDED.length_days, start_date=EXCLUDED.start_date,
                    phases=EXCLUDED.phases, tasks=EXCLUDED.tasks, applied_by=EXCLUDED.applied_by, applied_at=EXCLUDED.applied_at
                """, batch, farm, t.id(), t.name(), t.lengthDays(), start, write(t.phases()), write(t.tasks()), actor);
        return plan(farm, batch).orElseThrow();
    }

    public Plan updatePlan(UUID farm, UUID batch, int days, List<Phase> phases, List<Task> tasks) {
        jdbc.update("UPDATE production_batch_care_plans SET length_days=?, phases=?::jsonb, tasks=?::jsonb WHERE farm_id=? AND production_batch_id=?",
                days, write(phases), write(tasks), farm, batch);
        return plan(farm, batch).orElseThrow();
    }

    public Optional<Plan> plan(UUID farm, UUID batch) {
        return jdbc.query(PLANS + " WHERE p.farm_id=? AND p.production_batch_id=?", plan, farm, batch).stream().findFirst();
    }

    /** Every lot's plan, latest start first. */
    public List<Plan> plans(UUID farm) {
        return jdbc.query(PLANS + " WHERE p.farm_id=? ORDER BY p.start_date DESC", plan, farm);
    }

    /** A method of the lot's own, split off from the one it followed, named by the owner; the lot's plan now follows it. */
    public void split(UUID farm, UUID batch, UUID actor, String name, Plan from, int days, List<Phase> phases, List<Task> tasks) {
        UUID id = UUID.randomUUID();
        // A lot put back on another method and changed again gets a new one; the old stays a plain method.
        jdbc.update("UPDATE care_templates SET split_for_batch_id=NULL WHERE farm_id=? AND split_for_batch_id=?", farm, batch);
        jdbc.update("""
                INSERT INTO care_templates(id,farm_id,name,length_days,phases,tasks,created_by,updated_by,scope,breed,forked_from,
                    split_for_batch_id)
                SELECT ?,?,?,?,?::jsonb,?::jsonb,?,?,'LOT',(SELECT breed FROM care_templates WHERE farm_id=? AND id=?),?,?
                """, id, farm, name.strip(), days, write(phases), write(tasks), actor, actor, farm, from.templateId(),
                from.templateId(), batch);
        jdbc.update("UPDATE production_batch_care_plans SET template_id=?, template_name=? WHERE farm_id=? AND production_batch_id=?",
                id, name.strip(), farm, batch);
    }

    /** The lot's own method takes the lot's plan as it now is. */
    public void writeThrough(UUID farm, UUID template, UUID actor, int days, List<Phase> phases, List<Task> tasks) {
        jdbc.update("""
                UPDATE care_templates SET length_days=?, phases=?::jsonb, tasks=?::jsonb, updated_by=?, updated_at=now()
                WHERE farm_id=? AND id=?
                """, days, write(phases), write(tasks), actor, farm, template);
    }

    public boolean removePlan(UUID farm, UUID batch) {
        return jdbc.update("DELETE FROM production_batch_care_plans WHERE farm_id=? AND production_batch_id=?", farm, batch) > 0;
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Care template is not serialisable", e);
        }
    }

    private <T> T read(ResultSet r, String column, TypeReference<T> type) throws SQLException {
        try {
            return json.readValue(r.getString(column), type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored care template " + column + " is unreadable", e);
        }
    }
}
