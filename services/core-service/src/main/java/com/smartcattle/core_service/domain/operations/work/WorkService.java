package com.smartcattle.core_service.domain.operations.work;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Filter;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import tools.jackson.databind.json.JsonMapper;

@Service @RequiredArgsConstructor
public class WorkService {
    private final OperationsRepository repo;
    private final JdbcTemplate jdbc;
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final WorkNotificationRepository notifications;
    private final OperationsChangePublisher sync;
    private final WorkTaskRepository tasks;
    private final OperationsClock clock;
    private final WorkTimeService timeService;
    private final WorkTimeRepository times;
    private final JsonMapper auditJson=JsonMapper.builder().build();
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record WorkTask(UUID id,UUID farmId,UUID feedingScheduleId,UUID careScheduleId,UUID vaccinationScheduleId,LocalDateTime scheduledAt,
            UUID assignedMembershipId,String status,UUID createdBy,Instant createdAt,Instant updatedAt,
            SourceType sourceType,String title,String description,LocalDateTime dueAt,Priority priority,
            int progressPercent,String progressNote,String result,String cancellationReason,
            LocalDateTime startedAt,LocalDateTime completedAt,long version,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID timeSlotId,
            @JsonInclude(JsonInclude.Include.NON_NULL) TimingState timingState,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedStartsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedEndsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionRoundId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean deadlineOverdue,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean executionOverrun,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime evaluatedAt) {
        public WorkTask(UUID id,UUID farmId,UUID feedingScheduleId,UUID careScheduleId,UUID vaccinationScheduleId,LocalDateTime scheduledAt,
                        UUID member,String status,UUID actor,Instant createdAt,Instant updatedAt,SourceType sourceType,String title,String description,
                        LocalDateTime dueAt,Priority priority,int progressPercent,String progressNote,String result,String cancellationReason,
                        LocalDateTime startedAt,LocalDateTime completedAt,long version) {
            this(id,farmId,feedingScheduleId,careScheduleId,vaccinationScheduleId,scheduledAt,member,status,actor,createdAt,updatedAt,
                    sourceType,title,description,dueAt,priority,progressPercent,progressNote,result,cancellationReason,startedAt,completedAt,
                    version,null,null,null,null,null,null,null,null,null);
        }
    }
    @Transactional(readOnly=true)
    public PageResponse<WorkTask> list(UUID farm,int page,int size) {
        return list(farm,page,size,new Filter(null,null,null,null,null));
    }
    @Transactional(readOnly=true)
    public PageResponse<WorkTask> list(UUID farm,int page,int size,Filter filter) {
        guard.authorize(farm,false);
        OperationsPolicy.valid(filter.from()==null||filter.to()==null||!filter.from().isAfter(filter.to()),"from must not exceed to");
        UUID assignee=filter.assignedMembershipId();
        if(tenant.getRole()!=FarmRole.FARM_OWNER) {
            if(assignee!=null&&!assignee.equals(tenant.getMembershipId()))throw new AppException(ErrorCode.FORBIDDEN);
            assignee=tenant.getMembershipId();
        }
        var result=tasks.list(farm,page,size,assignee,filter);var now=clock.now();
        return new PageResponse<>(result.items().stream().map(task->evaluated(task,now)).toList(),result.page());
    }
    @Transactional(readOnly=true)
    public WorkTask get(UUID farm,UUID id) {
        guard.authorize(farm,false);var task=repo.get(WORK_TASK,farm,id,WorkTask.class);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!task.assignedMembershipId().equals(tenant.getMembershipId()))throw new OperationsNotFoundException();return evaluated(task,clock.now());
    }
    private WorkTask evaluated(WorkTask task,LocalDateTime now) {
        boolean active=task.status().equals("PLANNED")||task.status().equals("IN_PROGRESS");
        return new WorkTask(task.id(),task.farmId(),task.feedingScheduleId(),task.careScheduleId(),task.vaccinationScheduleId(),task.scheduledAt(),task.assignedMembershipId(),task.status(),task.createdBy(),task.createdAt(),task.updatedAt(),task.sourceType(),task.title(),task.description(),task.dueAt(),task.priority(),task.progressPercent(),task.progressNote(),task.result(),task.cancellationReason(),task.startedAt(),task.completedAt(),task.version(),task.timeSlotId(),task.timingState(),task.plannedStartsAt(),task.plannedEndsAt(),task.timePlanVersion(),task.executionRoundId(),
                active && task.dueAt()!=null && now.isAfter(task.dueAt()),task.status().equals("IN_PROGRESS") && task.plannedEndsAt()!=null && now.isAfter(task.plannedEndsAt()),now);
    }
    /** Caller owns farm lock and transaction. Unassigned schedules never fabricate tasks. */
    public void occurrence(UUID farm,UUID source,boolean feed,LocalDateTime at,UUID assignee,UUID actor,String state) {
        occurrence(farm,source,feed,at,assignee,actor,state,false);
    }
    public void occurrence(UUID farm,UUID source,boolean feed,LocalDateTime at,UUID assignee,UUID actor,String state,boolean explicitReplan) {
        var approved=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(feed?SourceType.FEEDING:SourceType.CARE,source),at.toLocalDate());
        if(approved.isPresent()) {
            assignee=approved.get().assignedMembershipId();
            if(feed && state.equals("PLANNED"))at=approved.get().rule().occurrence(at.toLocalDate()).startsAt();
        }
        if(assignee==null)return;
        // Backdated recording may encounter an already completed next occurrence.
        // Only a void (no remaining active result) may reopen it.
        if(feed&&state.equals("PLANNED")&&Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at=? and status='ACTIVE')",Boolean.class,farm,source,at))) state="COMPLETED";
        String column=feed?"feeding_schedule_id":"care_schedule_id";
        var existing=jdbc.query("select id from work_tasks where farm_id=? and "+column+"=? and scheduled_at=?",
                (r,n)->r.getObject(1,UUID.class),farm,source,at);
        if(existing.isEmpty()) {
            UUID id=UUID.randomUUID();repo.insert(WORK_TASK,values("id",id,"farm_id",farm,column,source,"scheduled_at",at,"assigned_membership_id",assignee,"created_by",actor,"status",state,
                    "progress_percent",state.equals("COMPLETED")?100:0,"completed_at",state.equals("COMPLETED")?clock.now():null));
            timeService.initializeOccurrence(farm,id,actor,explicitReplan);
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Source occurrence "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
            timeService.publishReleasedSiblings(tasks.get(farm,id),actor);
        } else reconcile(tasks.get(farm,existing.getFirst()),state,assignee,at,actor,"RESULT_STATE",explicitReplan);
    }
    /** Only an authorized future schedule PATCH may reconcile existing cancelled occurrences.
     * Materialization remains INSERT-only. Caller holds the farm lock and transaction.
     */
    public void reconcileFeedingPatch(UUID farm,UUID source,
            ScheduleRequest schedule,LocalDateTime now,UUID actor) {
        reconcileFeedingPatch(farm,source,schedule,now,actor,true);
    }
    public void reconcileFeedingPatch(UUID farm,UUID source,
            ScheduleRequest schedule,LocalDateTime now,UUID actor,boolean explicitReplan) {
        var rows=tasks.feedingAfter(farm,source,now);
        OperationsPolicy.valid(rows.size()<=10000,"Schedule PATCH exceeds 10000 existing future tasks");
        Map<LocalDateTime,WorkTask> existing=new HashMap<>();
        Set<LocalDateTime> desired=new TreeSet<>();
        if(schedule.assignedMembershipId()!=null)desired.add(schedule.startDate().atTime(schedule.scheduledTime()));
        for(var task:rows) {
            existing.put(task.scheduledAt(),task);
            if(task.status().equals("COMPLETED"))continue;
            var date=task.scheduledAt().toLocalDate();
            if(schedule.assignedMembershipId()!=null&&!date.isBefore(schedule.startDate())
                    &&(schedule.endDate()==null||!date.isAfter(schedule.endDate())))desired.add(date.atTime(schedule.scheduledTime()));
        }
        OperationsPolicy.valid(desired.size()<=10000,"Schedule PATCH exceeds 10000 replacement occurrences");
        for(var task:rows) {
            if(task.status().equals("COMPLETED"))continue;
            boolean retained=desired.contains(task.scheduledAt());
            String state=retained?"PLANNED":"CANCELLED";
            UUID assignee=retained?schedule.assignedMembershipId():task.assignedMembershipId();
            reconcile(task,state,assignee,task.scheduledAt(),actor,"SCHEDULE_RECONCILE",explicitReplan);
        }
        for(var at:desired) {
            // Preserve the source/time identity, including completed history, if it exists.
            if(!existing.containsKey(at))occurrence(farm,source,true,at,schedule.assignedMembershipId(),actor,"PLANNED",explicitReplan);
        }
    }
    /** One mutable aggregate task per vaccination schedule; caller holds farm lock and transaction.
     * Target/result history is immutable, but adding pending targets can reopen this aggregate.
     */
    public void vaccinationProgress(UUID farm,UUID source,LocalDateTime at,UUID assignee,UUID actor,String state) {
        vaccinationProgress(farm,source,at,assignee,actor,state,false);
    }
    public void vaccinationProgress(UUID farm,UUID source,LocalDateTime at,UUID assignee,UUID actor,String state,boolean explicitReplan) {
        if(assignee==null)return;
        var rows=jdbc.query("select id from work_tasks where farm_id=? and vaccination_schedule_id=?",
                (r,n)->r.getObject(1,UUID.class),farm,source);
        if(rows.isEmpty()) {
            var plan=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(SourceType.VACCINATION,source),at.toLocalDate());
            if(plan.isPresent())at=plan.get().rule().occurrence(at.toLocalDate()).startsAt();
            UUID id=UUID.randomUUID();
            repo.insert(WORK_TASK,values("id",id,"farm_id",farm,"vaccination_schedule_id",source,"scheduled_at",at,"assigned_membership_id",assignee,"created_by",actor,"status",state,
                    "progress_percent",state.equals("COMPLETED")?100:0,"completed_at",state.equals("COMPLETED")?clock.now():null));
            timeService.initializeOccurrence(farm,id,actor,explicitReplan);
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Vaccination aggregate "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
        } else {
            var old=tasks.get(farm,rows.getFirst());
            // A repaired date-only identity remains midnight; its planned bounds carry the real clock.
            boolean legacyIdentity=old.plannedStartsAt()==null||!old.scheduledAt().equals(old.plannedStartsAt());
            if(old.scheduledAt().toLocalDate().equals(at.toLocalDate())&&(!explicitReplan||legacyIdentity))at=old.scheduledAt();
            reconcile(old,state,assignee,at,actor,"VACCINATION_PROGRESS",explicitReplan);
        }
    }
    public void cancelPending(UUID farm,UUID source,boolean feed,UUID actor) {
        var ids=jdbc.query("select id from work_tasks where farm_id=? and "+(feed?"feeding_schedule_id":"care_schedule_id")+"=? and status in ('PLANNED','IN_PROGRESS')",(r,n)->r.getObject(1,UUID.class),farm,source);
        for(UUID id:ids) {
            var old=tasks.get(farm,id);
            reconcile(old,"CANCELLED",old.assignedMembershipId(),old.scheduledAt(),actor,"CANCEL");
        }
        if(feed)timeService.releaseCancelledFeedingOccurrences(farm,source,actor);
    }

    private void reconcile(WorkTask old,String requested,UUID assignee,LocalDateTime at,UUID actor,String action) {
        reconcile(old,requested,assignee,at,actor,action,false);
    }
    private void reconcile(WorkTask old,String requested,UUID assignee,LocalDateTime at,UUID actor,String action,boolean explicitReplan) {
        boolean executionChanged=!old.assignedMembershipId().equals(assignee)||!old.scheduledAt().equals(at);
        String state=requested;
        // Terminal source work must retain the assignee/time tied to its actual result
        // or cancellation. A legitimate target refresh can reopen it to PLANNED first.
        OperationsPolicy.available(!executionChanged||(!state.equals("COMPLETED")&&!state.equals("CANCELLED")),
                "Completed or cancelled source work cannot change assignee or schedule time");
        if(state.equals("PLANNED")&&old.status().equals("IN_PROGRESS")&&!executionChanged) state="IN_PROGRESS";
        if(state.equals(old.status())&&!executionChanged) {timeService.reconcileOccurrence(old.farmId(),old.id(),actor,explicitReplan);return;}
        var changes=values("status",state,"assigned_membership_id",assignee,"scheduled_at",at);
        if(state.equals("COMPLETED")) {
            changes.put("progress_percent",100);
            if(!old.status().equals("COMPLETED"))changes.put("completed_at",clock.now());
        } else if(state.equals("PLANNED")) {
            changes.putAll(values("progress_percent",0,"progress_note",null,"started_at",null,"completed_at",null));
        } else if(state.equals("CANCELLED")&&old.status().equals("COMPLETED")) {
            changes.putAll(values("progress_percent",0,"completed_at",null));
        }
        changes.putAll(timeService.timingChanges(old,state,assignee,at,explicitReplan));
        var updated=tasks.update(old.farmId(),old,changes);
        repo.audit(old.farmId(),actor,action,WORK_TASK,old.id(),auditJson.writeValueAsString(Map.of("before",old,"after",updated)));
        if(!old.assignedMembershipId().equals(assignee))notifications.assigned(old.farmId(),old.id());
        sync.workTask(actor,updated);
        timeService.notifyTiming(updated);timeService.publishReleasedSiblings(updated,actor);
    }
}
