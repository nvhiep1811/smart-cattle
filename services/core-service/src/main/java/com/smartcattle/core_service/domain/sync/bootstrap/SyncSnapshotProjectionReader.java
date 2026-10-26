package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjections;
import com.smartcattle.core_service.domain.sync.journal.SyncOperationProjections;

import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Item;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Closed table/record allowlist. The record fields also define the SQL column allowlist. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncSnapshotProjectionReader {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private static final Set<String> INTAKE_FIELDS = Set.of("source", "entryDate", "initialWeightKg", "initialHealthStatus");

    public enum Projection {
        CATTLE("cattle", SyncCoreProjections.Cattle.class),
        BARN("barns", SyncCoreProjections.Barn.class),
        PRODUCTION_BATCH("production_batches", SyncCoreProjections.ProductionBatch.class),
        GROWTH_RECORD("growth_records", SyncCoreProjections.Growth.class),
        FEED_TYPE("feed_types", SyncOperationProjections.FeedType.class),
        FEEDING_SCHEDULE("feeding_schedules", SyncOperationProjections.FeedingSchedule.class),
        DAILY_FEED_LOG("daily_feed_logs", SyncOperationProjections.DailyFeedLog.class),
        CARE_SCHEDULE("care_schedules", SyncOperationProjections.CareSchedule.class),
        CARE_RECORD("care_records", SyncOperationProjections.CareRecord.class),
        VACCINATION_SCHEDULE("vaccination_schedules", SyncOperationProjections.VaccinationSchedule.class),
        VACCINATION_TARGET("vaccination_targets", SyncOperationProjections.VaccinationTarget.class),
        VACCINATION_RECORD("vaccination_records", SyncOperationProjections.VaccinationRecord.class),
        WORK_TASK("work_tasks", SyncOperationProjections.OfflineWorkTask.class);
        final String table;
        final Class<?> recordType;
        Projection(String table, Class<?> recordType) { this.table = table; this.recordType = recordType; }
    }

    public long count(Projection projection, Binding binding) {
        var query = source(projection, binding);
        return jdbc.queryForObject("SELECT count(*) " + query.sql(), Long.class, query.args().toArray());
    }

    public List<Item> read(Projection projection, Binding binding, int offset, int limit) {
        var query = source(projection, binding);
        String fields = Arrays.stream(projection.recordType.getRecordComponents()).map(field -> {
            String planned=plannedField(projection,field.getName());
            if(planned!=null)return "'"+field.getName()+"',p."+planned;
            String alias = projection == Projection.CATTLE && INTAKE_FIELDS.contains(field.getName()) ? "i" : "t";
            String column = field.getName().replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
            return "'" + field.getName() + "'," + alias + "." + column;
        }).collect(Collectors.joining(","));
        var args = new ArrayList<>(query.args()); args.add(limit); args.add(offset);
        return jdbc.query("SELECT t.id,jsonb_build_object(" + fields + ")::text AS payload " + query.sql()
                + " ORDER BY t.id LIMIT ? OFFSET ?", (r, n) -> {
                    // Decode directly into typed BigDecimal fields; an intermediate default tree rounds to double.
                    Object typed = json.readValue(r.getString("payload"), projection.recordType);
                    return new Item(EntityType.valueOf(projection.name()), r.getObject("id", UUID.class), json.valueToTree(typed));
                }, args.toArray());
    }

    private Source source(Projection projection, Binding binding) {
        var args = new ArrayList<Object>(); args.add(binding.farmId());
        String sql = "FROM " + projection.table + " t";
        if (projection == Projection.CATTLE) sql += " JOIN cattle_intake_records i ON i.farm_id=t.farm_id AND i.cattle_id=t.id";
        String planSource=planSource(projection);
        if(planSource!=null)sql+=" LEFT JOIN work_time_plans p ON p.farm_id=t.farm_id AND p."+planSource+"=t.id";
        sql += " WHERE t.farm_id=?";
        if (projection == Projection.CATTLE) sql += " AND t.deleted_at IS NULL";
        if (projection == Projection.GROWTH_RECORD) sql += " AND EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=t.farm_id AND c.id=t.cattle_id AND c.deleted_at IS NULL)";
        if (!binding.farmRole().equals("FARM_OWNER")) {
            switch (projection) {
                case FEEDING_SCHEDULE, CARE_SCHEDULE, VACCINATION_SCHEDULE, WORK_TASK -> {
                    sql += " AND t.assigned_membership_id=?"; args.add(binding.membershipId());
                }
                case VACCINATION_TARGET -> {
                    sql += " AND EXISTS (SELECT 1 FROM vaccination_schedules s WHERE s.farm_id=t.farm_id AND s.id=t.schedule_id AND s.assigned_membership_id=?)";
                    args.add(binding.membershipId());
                }
                default -> { /* Same farm-wide read policy as the corresponding online projection. */ }
            }
        }
        return new Source(sql, args);
    }
    private String planSource(Projection projection) {
        return switch(projection) {case FEEDING_SCHEDULE->"feeding_schedule_id";case CARE_SCHEDULE->"care_schedule_id";case VACCINATION_SCHEDULE->"vaccination_schedule_id";default->null;};
    }
    private String plannedField(Projection projection,String name) {
        if(planSource(projection)==null)return null;
        return switch(name) {case "durationMinutes"->"duration_minutes";case "timePlanVersion"->"version";case "executionRoundId"->"execution_round_id";case "scheduledTime"->projection==Projection.VACCINATION_SCHEDULE?"start_time":null;default->null;};
    }
    private record Source(String sql, List<Object> args) { }
}
