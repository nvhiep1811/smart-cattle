package com.smartcattle.core_service.domain.operations.shared;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedTypeOption;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Medication;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Status;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import com.fasterxml.jackson.core.JsonProcessingException;

/** Typed persistence boundary. Generic SQL helpers and column names stay private. */
@Repository @RequiredArgsConstructor
public class OperationsRepository {
    public enum Table {
        FEED_TYPE("feed_types"), FEED_SCHEDULE("feeding_schedules"), FEED_LOG("daily_feed_logs"),
        CARE_SCHEDULE("care_schedules"), CARE_RECORD("care_records"), WORK_TASK("work_tasks"),
        MEDICATION("medications"), HEALTH_RECORD("health_records"), TREATMENT_RECORD("treatment_records"),
        VACCINATION_SCHEDULE("vaccination_schedules"), VACCINATION_TARGET("vaccination_targets"), VACCINATION_RECORD("vaccination_records");
        public final String sql;
        Table(String sql) {this.sql=sql;}
    }
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public LocalDate cattleEntryDate(UUID farm,UUID cattle) {
        return jdbc.query("select entry_date from cattle_intake_records where farm_id=? and cattle_id=?",
                (r,n)->r.getObject(1,LocalDate.class),farm,cattle)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    private <T> T get(Table table,UUID farm,UUID id,Class<T> type) {
        var rows=jdbc.query("select "+rowExpression(table)+" from "+table.sql+" t where farm_id=? and id=?",(r,n)->decode(r.getString(1),type),farm,id);
        return rows.stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    private <T> PageResponse<T> list(Table table,UUID farm,int page,int size,UUID assignee,Class<T> type) {
        PageResponse.validate(page,size);
        String where=" where farm_id=?"+(assignee==null?"":" and assigned_membership_id=?");
        var args=new ArrayList<Object>();args.add(farm);if(assignee!=null)args.add(assignee);
        long total=jdbc.queryForObject("select count(*) from "+table.sql+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        return PageResponse.of(jdbc.query("select "+rowExpression(table)+" from "+table.sql+" t"+where+" order by created_at,id limit ? offset ?",
                (r,n)->decode(r.getString(1),type),args.toArray()),page,size,total);
    }
    private String rowExpression(Table table) {
        String sourceColumn = switch (table) {
            case FEED_SCHEDULE -> "feeding_schedule_id";
            case CARE_SCHEDULE -> "care_schedule_id";
            case VACCINATION_SCHEDULE -> "vaccination_schedule_id";
            default -> null;
        };
        if (sourceColumn == null) return "row_to_json(t)::text";
        String clock = table == Table.VACCINATION_SCHEDULE ? ",'scheduled_time',p.start_time" : "";
        return "(to_jsonb(t)||coalesce((select jsonb_build_object('duration_minutes',p.duration_minutes,'time_plan_version',p.version,'execution_round_id',p.execution_round_id"
                +clock+") from work_time_plans p where p.farm_id=t.farm_id and p."+sourceColumn+"=t.id),'{}'::jsonb))::text";
    }
    private <T> T decode(String raw,Class<T> type) {
        try {
            // Preserve NUMERIC values before tree conversion, without changing the shared mapper.
            var node=json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).readTree(raw);
            var camel=json.createObjectNode();
            node.properties().forEach(e->{String[] words=e.getKey().split("_");StringBuilder key=new StringBuilder(words[0]);
                for(int i=1;i<words.length;i++)key.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
                camel.set(key.toString(),e.getValue());});
            return json.treeToValue(camel,type);
        } catch(JsonProcessingException e) {throw new IllegalStateException("Invalid persisted operations row",e);}
    }
    private void insert(Table table,Map<String,Object> values) {
        jdbc.update("insert into "+table.sql+" ("+String.join(",",values.keySet())+") values ("+String.join(",",Collections.nCopies(values.size(),"?"))+")",values.values().toArray());
    }
    private void update(Table table,UUID farm,UUID id,Map<String,Object> values) {
        var args=new ArrayList<>(values.values());args.add(farm);args.add(id);
        jdbc.update("update "+table.sql+" set "+String.join(",",values.keySet().stream().map(k->k+"=?").toList())+" where farm_id=? and id=?",args.toArray());
    }
    private static Map<String,Object> values(Object... pairs) {
        var result=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)result.put((String)pairs[i],pairs[i+1]);return result;
    }
    public void audit(UUID farm,UUID actor,String action,Table table,UUID id,String detail) {
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,actor,action,table.name(),id,detail);
    }

    public FeedType getFeedType(UUID farm, UUID id) { return get(Table.FEED_TYPE,farm,id,FeedType.class); }
    public FeedSchedule getFeedSchedule(UUID farm, UUID id) { return get(Table.FEED_SCHEDULE,farm,id,FeedSchedule.class); }
    public FeedLog getFeedLog(UUID farm, UUID id) { return get(Table.FEED_LOG,farm,id,FeedLog.class); }
    public CareSchedule getCareSchedule(UUID farm, UUID id) { return get(Table.CARE_SCHEDULE,farm,id,CareSchedule.class); }
    public CareRecord getCareRecord(UUID farm, UUID id) { return get(Table.CARE_RECORD,farm,id,CareRecord.class); }
    public Medication getMedication(UUID farm, UUID id) { return get(Table.MEDICATION,farm,id,Medication.class); }
    public HealthRecord getHealthRecord(UUID farm, UUID id) { return get(Table.HEALTH_RECORD,farm,id,HealthRecord.class); }
    public TreatmentRecord getTreatmentRecord(UUID farm, UUID id) { return get(Table.TREATMENT_RECORD,farm,id,TreatmentRecord.class); }
    public VaccinationSchedule getVaccinationSchedule(UUID farm, UUID id) { return get(Table.VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class); }
    public VaccinationTarget getVaccinationTarget(UUID farm, UUID id) { return get(Table.VACCINATION_TARGET,farm,id,VaccinationTarget.class); }
    public VaccinationRecord getVaccinationRecord(UUID farm, UUID id) { return get(Table.VACCINATION_RECORD,farm,id,VaccinationRecord.class); }
    public WorkTask getWorkTask(UUID farm, UUID id) { return get(Table.WORK_TASK,farm,id,WorkTask.class); }

    public PageResponse<FeedType> listFeedTypes(UUID farm,int page,int size) { return list(Table.FEED_TYPE,farm,page,size,null,FeedType.class); }
    public PageResponse<FeedTypeOption> activeFeedTypeOptions(UUID farm, String search, int limit) {
        String from = " FROM feed_types WHERE farm_id=? AND status='ACTIVE' AND strpos(lower(name),lower(?))>0";
        long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, farm, search);
        var rows = jdbc.query("SELECT id,name,unit" + from + " ORDER BY lower(name),id LIMIT ?",
                (row, n) -> new FeedTypeOption(row.getObject("id", UUID.class), row.getString("name"), row.getString("unit")),
                farm, search, limit);
        return PageResponse.of(rows, 0, limit, total);
    }
    public PageResponse<FeedSchedule> listFeedSchedules(UUID farm,int page,int size,UUID assignee) { return list(Table.FEED_SCHEDULE,farm,page,size,assignee,FeedSchedule.class); }
    public PageResponse<FeedLog> listFeedLogs(UUID farm,int page,int size) { return list(Table.FEED_LOG,farm,page,size,null,FeedLog.class); }
    public PageResponse<CareSchedule> listCareSchedules(UUID farm,int page,int size,UUID assignee) { return list(Table.CARE_SCHEDULE,farm,page,size,assignee,CareSchedule.class); }
    public PageResponse<CareRecord> listCareRecords(UUID farm,int page,int size) { return list(Table.CARE_RECORD,farm,page,size,null,CareRecord.class); }
    public PageResponse<Medication> listMedications(UUID farm,int page,int size) { return list(Table.MEDICATION,farm,page,size,null,Medication.class); }
    public PageResponse<HealthRecord> listHealthRecords(UUID farm,int page,int size) { return list(Table.HEALTH_RECORD,farm,page,size,null,HealthRecord.class); }
    public PageResponse<TreatmentRecord> listTreatmentRecords(UUID farm,int page,int size) { return list(Table.TREATMENT_RECORD,farm,page,size,null,TreatmentRecord.class); }
    public PageResponse<VaccinationSchedule> listVaccinationSchedules(UUID farm,int page,int size,UUID assignee) { return list(Table.VACCINATION_SCHEDULE,farm,page,size,assignee,VaccinationSchedule.class); }
    public PageResponse<VaccinationRecord> listVaccinationRecords(UUID farm,int page,int size) { return list(Table.VACCINATION_RECORD,farm,page,size,null,VaccinationRecord.class); }
    /** Effective vaccination history for Agent/MCP: active rows on nondeleted cattle, ordered vaccinated_at DESC, id DESC. */
    public PageResponse<VaccinationRecord> listActiveVaccinationRecords(UUID farm, UUID cattleId, int page, int size) {
        PageResponse.validate(page, size);
        String where = """
                 WHERE t.farm_id=? AND t.record_status='ACTIVE'
                   AND EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=t.farm_id AND c.id=t.cattle_id AND c.deleted_at IS NULL)
                """ + (cattleId == null ? "" : " AND t.cattle_id=?");
        var args = new ArrayList<Object>();
        args.add(farm);
        if (cattleId != null) {
            args.add(cattleId);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM vaccination_records t" + where, Long.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        return PageResponse.of(jdbc.query("SELECT " + rowExpression(Table.VACCINATION_RECORD)
                        + " FROM vaccination_records t" + where + " ORDER BY t.vaccinated_at DESC,t.id DESC LIMIT ? OFFSET ?",
                (r, n) -> decode(r.getString(1), VaccinationRecord.class), args.toArray()),
                page, size, total);
    }

    public void insertFeedType(UUID farm,UUID id,FeedTypeWrite write) {
        var fields=feedTypeFields(write);fields.putAll(values("id",id,"farm_id",farm));insert(Table.FEED_TYPE,fields);
    }
    public void updateFeedType(UUID farm,UUID id,FeedTypeWrite write) {
        var fields=feedTypeFields(write);fields.put("updated_at",timestamp());update(Table.FEED_TYPE,farm,id,fields);
    }
    private Map<String,Object> feedTypeFields(FeedTypeWrite write) {
        return values("name",write.name(),"unit",write.unit(),"kg_per_unit",write.kgPerUnit(),
                "reference_price",write.referencePrice(),"status",write.status().name());
    }
    public void insertFeedSchedule(UUID farm,UUID id,UUID actor,FeedScheduleWrite write) {
        var fields=feedScheduleFields(write);fields.putAll(values("id",id,"farm_id",farm,"created_by",actor,"status","PLANNED"));insert(Table.FEED_SCHEDULE,fields);
    }
    public void updateFeedSchedule(UUID farm,UUID id,FeedScheduleWrite write) {
        var fields=feedScheduleFields(write);fields.put("updated_at",timestamp());update(Table.FEED_SCHEDULE,farm,id,fields);
    }
    private Map<String,Object> feedScheduleFields(FeedScheduleWrite write) {
        return values("barn_id",write.barnId(),"production_batch_id",write.productionBatchId(),"feed_type_id",write.feedTypeId(),
                "planned_quantity",write.plannedQuantity(),"scheduled_time",write.scheduledTime(),"start_date",write.startDate(),
                "end_date",write.endDate(),"frequency",write.frequency().name(),"assigned_membership_id",write.assignedMembershipId());
    }
    public void cancelFeedSchedule(UUID farm,UUID id,LocalDateTime effectiveAt) {
        update(Table.FEED_SCHEDULE,farm,id,values("status","CANCELLED","cancellation_effective_at",effectiveAt,"updated_at",timestamp()));
    }
    public void updateFeedScheduleStatus(UUID farm,UUID id,ScheduleStatus status) {
        update(Table.FEED_SCHEDULE,farm,id,values("status",status.name(),"updated_at",timestamp()));
    }
    public void insertFeedLog(UUID farm,UUID id,UUID actor,FeedLogWrite write) {
        insert(Table.FEED_LOG,values("id",id,"farm_id",farm,"barn_id",write.barnId(),"production_batch_id",write.productionBatchId(),
                "feed_type_id",write.feedTypeId(),"schedule_id",write.scheduleId(),"occurrence_at",write.occurrenceAt(),"fed_at",write.fedAt(),
                "quantity",write.quantity(),"unit",write.unit(),"unit_price",write.unitPrice(),"quantity_kg",write.quantityKg(),
                "cost_amount",write.costAmount(),"note",write.note(),"status","ACTIVE","created_by",actor,
                "work_task_id",write.workTaskId(),"fed_by",write.fedBy()!=null?write.fedBy():actor));
    }
    public void voidFeedLog(UUID farm,UUID id,UUID actor,String reason) {
        update(Table.FEED_LOG,farm,id,values("status","VOIDED","void_reason",reason,"voided_by",actor,"voided_at",timestamp()));
    }
    public void insertCareSchedule(UUID farm,UUID id,UUID actor,CareScheduleWrite write) {
        var fields=careScheduleFields(write);fields.putAll(values("id",id,"farm_id",farm,"created_by",actor,"status","PLANNED"));insert(Table.CARE_SCHEDULE,fields);
    }
    public void updateCareSchedule(UUID farm,UUID id,CareScheduleWrite write) {
        var fields=careScheduleFields(write);fields.put("updated_at",timestamp());update(Table.CARE_SCHEDULE,farm,id,fields);
    }
    private Map<String,Object> careScheduleFields(CareScheduleWrite write) {
        return values("barn_id",write.barnId(),"cattle_id",write.cattleId(),"task_content",write.taskContent(),"scheduled_at",write.scheduledAt(),
                "priority",write.priority().name(),"assigned_membership_id",write.assignedMembershipId());
    }
    public void updateCareScheduleStatus(UUID farm,UUID id,ScheduleStatus status) {
        update(Table.CARE_SCHEDULE,farm,id,values("status",status.name(),"updated_at",timestamp()));
    }
    public void insertCareRecord(UUID farm,UUID id,UUID actor,CareRecordWrite write) {
        insert(Table.CARE_RECORD,values("id",id,"farm_id",farm,"barn_id",write.barnId(),"cattle_id",write.cattleId(),"schedule_id",write.scheduleId(),
                "performed_at",write.performedAt(),"content",write.content(),"result",write.result(),"note",write.note(),"created_by",actor));
    }
    public void insertMedication(UUID farm,UUID id,MedicationWrite write) {
        var fields=medicationFields(write);fields.putAll(values("id",id,"farm_id",farm));insert(Table.MEDICATION,fields);
    }
    public void updateMedication(UUID farm,UUID id,MedicationWrite write) {
        var fields=medicationFields(write);fields.put("updated_at",timestamp());update(Table.MEDICATION,farm,id,fields);
    }
    private Map<String,Object> medicationFields(MedicationWrite write) {
        return values("name",write.name(),"dosage_form",write.dosageForm(),"unit",write.unit(),"basic_instructions",write.basicInstructions(),
                "withdrawal_period_days",write.withdrawalPeriodDays(),"reference_price",write.referencePrice(),"status",write.status().name());
    }
    public void insertHealthRecord(UUID farm,UUID id,UUID actor,HealthRecordWrite write) {
        insert(Table.HEALTH_RECORD,values("id",id,"farm_id",farm,"cattle_id",write.cattleId(),"observed_at",write.observedAt(),
                "symptoms",write.symptoms(),"temperature",write.temperature(),"severity",write.severity().name(),"follow_up",write.followUp(),
                "note",write.note(),"created_by",actor));
    }
    public void insertTreatment(UUID farm,UUID id,UUID actor,TreatmentWrite write) {
        insert(Table.TREATMENT_RECORD,values("id",id,"farm_id",farm,"cattle_id",write.cattleId(),"health_record_id",write.healthRecordId(),"medication_id",write.medicationId(),
                "condition_description",write.conditionDescription(),"dosage",write.dosage(),"started_at",write.startedAt(),"ended_at",write.endedAt(),"result",write.result(),
                "quantity_used",write.quantityUsed(),"unit_price",write.unitPrice(),"cost_amount",write.costAmount(),"medication_name",write.medicationName(),
                "medication_unit",write.medicationUnit(),"dosage_form",write.dosageForm(),"basic_instructions",write.basicInstructions(),
                "withdrawal_period_days",write.withdrawalPeriodDays(),"created_by",actor));
    }
    public void insertVaccinationSchedule(UUID farm,UUID id,UUID actor,VaccinationScheduleWrite write) {
        var fields=vaccinationScheduleFields(write);fields.putAll(values("id",id,"farm_id",farm,"created_by",actor));insert(Table.VACCINATION_SCHEDULE,fields);
    }
    public void updateVaccinationSchedule(UUID farm,UUID id,VaccinationScheduleWrite write) {
        var fields=vaccinationScheduleFields(write);fields.put("updated_at",timestamp());update(Table.VACCINATION_SCHEDULE,farm,id,fields);
    }
    private Map<String,Object> vaccinationScheduleFields(VaccinationScheduleWrite write) {
        return values("target_scope",write.targetScope().name(),"barn_id",write.barnId(),"vaccine_name",write.vaccineName(),"prevented_disease",write.preventedDisease(),
                "planned_dosage",write.plannedDosage(),"scheduled_date",write.scheduledDate(),"assigned_membership_id",write.assignedMembershipId(),"status",write.status().name());
    }
    public void updateVaccinationScheduleStatus(UUID farm,UUID id,VaccinationDtos.ScheduleStatus status) {
        update(Table.VACCINATION_SCHEDULE,farm,id,values("status",status.name(),"updated_at",timestamp()));
    }
    public void insertVaccinationTarget(UUID farm,UUID id,UUID schedule,UUID cattle) {
        insert(Table.VACCINATION_TARGET,values("id",id,"farm_id",farm,"schedule_id",schedule,"cattle_id",cattle,"status","PENDING"));
    }
    public void removeVaccinationTarget(UUID farm,UUID id,String reason) {
        update(Table.VACCINATION_TARGET,farm,id,values("selected",false,"status","SKIPPED","reason",reason,"updated_at",timestamp()));
    }
    public void reselectVaccinationTarget(UUID farm,UUID id) {
        update(Table.VACCINATION_TARGET,farm,id,values("selected",true,"updated_at",timestamp()));
    }
    public void updateVaccinationTargetStatus(UUID farm,UUID id,VaccinationDtos.TargetStatus status,String reason) {
        update(Table.VACCINATION_TARGET,farm,id,values("status",status.name(),"reason",reason,"updated_at",timestamp()));
    }
    public void completeVaccinationTarget(UUID farm,UUID id) {
        update(Table.VACCINATION_TARGET,farm,id,values("status","COMPLETED","updated_at",timestamp()));
    }
    public void insertVaccinationRecord(UUID farm,UUID id,UUID actor,VaccinationRecordWrite write) {
        insert(Table.VACCINATION_RECORD,values("id",id,"farm_id",farm,"cattle_id",write.cattleId(),"schedule_id",write.scheduleId(),"target_id",write.targetId(),
                "vaccine_name",write.vaccineName(),"dosage",write.dosage(),"vaccinated_at",write.vaccinatedAt(),"vaccine_lot",write.vaccineLot(),
                "reaction",write.reaction(),"note",write.note(),"created_by",actor,"execution_session_id",write.executionSessionId()));
    }
    public void insertStandaloneTask(UUID farm,UUID id,UUID actor,StandaloneTaskWrite write) {
        insert(Table.WORK_TASK,values("id",id,"farm_id",farm,"title",write.title(),"description",write.description(),"scheduled_at",write.scheduledAt(),
                "due_at",write.dueAt(),"priority",write.priority().name(),"assigned_membership_id",write.assignedMembershipId(),"status","PLANNED","created_by",actor));
    }
    public void insertSourceTask(UUID farm,UUID id,UUID actor,SourceRef source,LocalDateTime at,UUID assignee,Status status,LocalDateTime completedAt) {
        String column=switch(source.type()) {
            case FEEDING -> "feeding_schedule_id";
            case CARE -> "care_schedule_id";
            case VACCINATION -> "vaccination_schedule_id";
            case STANDALONE -> throw new IllegalArgumentException("Expected source schedule");
        };
        insert(Table.WORK_TASK,values("id",id,"farm_id",farm,column,source.id(),"scheduled_at",at,"assigned_membership_id",assignee,"created_by",actor,
                "status",status.name(),"progress_percent",status==Status.COMPLETED?100:0,"completed_at",completedAt));
    }

    /** Full initial snapshot: null clears a field. Caller merges retained values before writing.
     * Creation owns the task version and timestamps; this write must not increment them.
     */
    public void initializeWorkTiming(UUID farm,UUID id,UUID slot,TimingState state,LocalDateTime startsAt,
                                     LocalDateTime endsAt,Long planVersion,UUID round) {
        update(Table.WORK_TASK,farm,id,values("time_slot_id",slot,"timing_state",state.name(),"planned_starts_at",startsAt,
                "planned_ends_at",endsAt,"time_plan_version",planVersion,"execution_round_id",round));
    }

    /** Source authorization lookup without raw row maps or caller-selected projections. */
    public void requireSource(UUID farm,SourceRef source) {
        Table table=sourceTable(source);
        var ids=jdbc.query("select id from "+table.sql+" where farm_id=? and id=?",(row,n)->row.getObject(1,UUID.class),farm,source.id());
        if(ids.isEmpty())throw new OperationsNotFoundException();
    }
    public void touchSource(UUID farm,SourceRef source) {
        if(source.type()==SourceType.STANDALONE)
            throw new IllegalArgumentException("Expected source schedule");
        update(sourceTable(source),farm,source.id(),values("updated_at",timestamp()));
    }
    public void updateFeedingAssignment(UUID farm,UUID id,UUID assignee,LocalTime splitStartTime) {
        var fields=values("assigned_membership_id",assignee,"updated_at",timestamp());
        if(splitStartTime!=null)fields.put("scheduled_time",splitStartTime);
        update(Table.FEED_SCHEDULE,farm,id,fields);
    }
    private Table sourceTable(SourceRef source) {
        return switch(source.type()) {
            case STANDALONE -> Table.WORK_TASK;
            case FEEDING -> Table.FEED_SCHEDULE;
            case CARE -> Table.CARE_SCHEDULE;
            case VACCINATION -> Table.VACCINATION_SCHEDULE;
        };
    }
    private Timestamp timestamp() { return Timestamp.from(Instant.now()); }
}
