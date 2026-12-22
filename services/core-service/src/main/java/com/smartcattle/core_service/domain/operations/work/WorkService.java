package com.smartcattle.core_service.domain.operations.work;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Filter;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.AssigneeOption;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Status;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;

@Service @RequiredArgsConstructor
public class WorkService {
    private final OperationsRepository repo;
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final WorkNotifications notifications;
    private final OperationsChangePublisher sync;
    private final WorkTaskRepository tasks;
    private final OperationsClock clock;
    private final WorkTimeService timeService;
    private final WorkTimeRepository times;
    private final JsonMapper auditJson=JsonMapper.builder().build();
    @Transactional(readOnly = true)
    public PageResponse<AssigneeOption> assignees(UUID farm, String search) {
        guard.authorize(farm, true);
        return times.assigneeOptions(farm, search == null ? "" : search.strip(), 10);
    }

    @Transactional(readOnly=true)
    public PageResponse<WorkTask> list(UUID farm,int page,int size) {
        return list(farm,page,size,new Filter(null,null,null,null,null));
    }
    @Transactional(readOnly=true)
    public PageResponse<WorkTask> list(UUID farm,int page,int size,Filter filter) {
        return list(farm,page,size,filter,null);
    }
    public record Agenda(LocalDateTime now, boolean today, boolean overdue, boolean priority, int limit) {}

    @Transactional(readOnly=true)
    public PageResponse<WorkTask> openAgenda(UUID farm, Agenda agenda) {
        var start=agenda.today() ? agenda.now().toLocalDate().atStartOfDay() : null;
        return list(farm,0,agenda.limit(),new Filter(null,null,null,start,start==null ? null : start.plusDays(1)),agenda);
    }
    private PageResponse<WorkTask> list(UUID farm,int page,int size,Filter filter,Agenda agenda) {
        guard.authorize(farm,false);
        OperationsPolicy.valid(filter.from()==null||filter.to()==null||!filter.from().isAfter(filter.to()),"from must not exceed to");
        UUID assignee=filter.assignedMembershipId();
        if(tenant.getRole()!=FarmRole.FARM_OWNER) {
            if(assignee!=null&&!assignee.equals(tenant.getMembershipId()))throw new AppException(ErrorCode.FORBIDDEN);
            assignee=tenant.getMembershipId();
        }
        var result=agenda!=null ? tasks.list(farm,page,size,assignee,filter,agenda) : tasks.list(farm,page,size,assignee,filter);
        var now=agenda!=null ? agenda.now() : clock.now();
        return new PageResponse<>(result.items().stream().map(task->evaluated(task,now)).toList(),result.page());
    }
    @Transactional(readOnly=true)
    public WorkTask get(UUID farm,UUID id) {
        guard.authorize(farm,false);var task=repo.getWorkTask(farm,id);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!task.assignedMembershipId().equals(tenant.getMembershipId())
                &&!tasks.sharedWith(farm,id,tenant.getMembershipId()))throw new OperationsNotFoundException();return evaluated(task,clock.now());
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
        if(feed&&state.equals("PLANNED")&&tasks.activeFeedingResultExists(farm,source,at)) state="COMPLETED";
        var existing=tasks.sourceOccurrenceIds(farm,feed?SourceType.FEEDING:SourceType.CARE,source,at);
        if(existing.isEmpty()) {
            UUID id=UUID.randomUUID();repo.insertSourceTask(farm,id,actor,new SourceRef(feed?SourceType.FEEDING:SourceType.CARE,source),at,assignee,Status.valueOf(state),state.equals("COMPLETED")?clock.now():null);
            timeService.initializeOccurrence(farm,id,actor,explicitReplan);
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Source occurrence "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.getWorkTask(farm,id));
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
        var rows=tasks.vaccinationTaskIds(farm,source);
        if(rows.isEmpty()) {
            var plan=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(SourceType.VACCINATION,source),at.toLocalDate());
            if(plan.isPresent())at=plan.get().rule().occurrence(at.toLocalDate()).startsAt();
            UUID id=UUID.randomUUID();
            repo.insertSourceTask(farm,id,actor,new SourceRef(SourceType.VACCINATION,source),at,assignee,Status.valueOf(state),state.equals("COMPLETED")?clock.now():null);
            timeService.initializeOccurrence(farm,id,actor,explicitReplan);
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Vaccination aggregate "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.getWorkTask(farm,id));
        } else {
            var old=tasks.get(farm,rows.getFirst());
            // A repaired date-only identity remains midnight; its planned bounds carry the real clock.
            boolean legacyIdentity=old.plannedStartsAt()==null||!old.scheduledAt().equals(old.plannedStartsAt());
            if(old.scheduledAt().toLocalDate().equals(at.toLocalDate())&&(!explicitReplan||legacyIdentity))at=old.scheduledAt();
            reconcile(old,state,assignee,at,actor,"VACCINATION_PROGRESS",explicitReplan);
        }
    }
    public void cancelPending(UUID farm,UUID source,boolean feed,UUID actor) {
        var ids=tasks.pendingSourceTaskIds(farm,feed?SourceType.FEEDING:SourceType.CARE,source);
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
        var changes=new WorkTaskPatch().status(state).assignedMembershipId(assignee).scheduledAt(at);
        if(state.equals("COMPLETED")) {
            changes.progressPercent(100);
            if(!old.status().equals("COMPLETED"))changes.completedAt(clock.now());
        } else if(state.equals("PLANNED")) {
            changes.progressPercent(0).progressNote(null).startedAt(null).completedAt(null);
        } else if(state.equals("CANCELLED")&&old.status().equals("COMPLETED")) {
            changes.progressPercent(0).completedAt(null);
        }
        changes.merge(timeService.timingChanges(old,state,assignee,at,explicitReplan));
        var updated=tasks.update(old.farmId(),old,changes);
        repo.audit(old.farmId(),actor,action,WORK_TASK,old.id(),auditJson.writeValueAsString(Map.of("before",old,"after",updated)));
        if(!old.assignedMembershipId().equals(assignee))notifications.assigned(old.farmId(),old.id());
        sync.workTask(actor,updated);
        timeService.notifyTiming(updated);timeService.publishReleasedSiblings(updated,actor);
    }
}
