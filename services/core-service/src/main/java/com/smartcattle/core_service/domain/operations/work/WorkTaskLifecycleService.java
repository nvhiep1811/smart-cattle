package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.ProgressRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.StandaloneTaskWrite;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkTaskLifecycleService {
    private final WorkTaskRepository tasks;
    private final OperationsRepository operations;
    private final OperationsPolicy policy;
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    /** How early a worker may start work under review. */
    static final java.time.Duration EARLY_START=java.time.Duration.ofMinutes(30);
    private final OperationsClock clock;
    private final WorkNotifications notifications;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopes;
    private final WorkTimeService timeService;
    private final WorkTimeRepository times;
    private final JsonMapper auditJson=JsonMapper.builder().build();

    public WorkTask create(UUID farm,String key,CreateRequest request) {
        return guard.execute(farm,true,"POST","/work-tasks",key,request,WorkTask.class,()->{
            UUID actor=guard.authorize(farm,true),id=UUID.randomUUID();policy.assignee(farm,request.assignedMembershipId());
            valid(request.busyUntil()!=null,"busyUntil is required; dueAt is not an occupied interval");
            Window window = new Window(request.scheduledAt(),request.busyUntil());
            operations.insertStandaloneTask(farm,id,actor,new StandaloneTaskWrite(request.title(),request.description(),request.scheduledAt(),request.dueAt(),request.priority(),request.assignedMembershipId()));
            var plan=timeService.planStandaloneAssignment(farm,id,request.assignedMembershipId(),window,0L);
            var slot=times.reserveStandaloneSlot(plan,window);
            tasks.reserveInitialTiming(farm,id,slot.id(),window,plan.version());
            scopes.touch(farm,request.assignedMembershipId());var result=tasks.get(farm,id);
            operations.audit(farm,actor,"CREATE",WORK_TASK,id,auditJson.writeValueAsString(Map.of("after",result)));
            notifications.assigned(farm,id);sync.workTask(actor,result);return result;
        });
    }
    /** Caller holds the farm lock; checked before BOTH HTTP and sync receipt reads. */
    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask requireCurrentTaskAccess(UUID farm,UUID id) {
        UUID actor=guard.authorize(farm,false);
        var role=tasks.currentActorRole(farm,actor);
        var task=tasks.get(farm,id);
        if(!FarmRole.FARM_OWNER.name().equals(role)&&!task.assignedMembershipId().equals(tenant.getMembershipId())
                &&!tasks.sharedWith(farm,id,tenant.getMembershipId()))
            throw new OperationsNotFoundException();
        return task;
    }
    public WorkTask patch(UUID farm,UUID id,String key,PatchRequest request) {
        return command(farm,id,key,true,"PATCH","",request,request.expectedVersion(),
                (before,actor)->patchLocked(before,actor,request));
    }
    /** Only the package-local offboarding adapter calls this, inside Farm's versioned security transaction.
     * No REST/Sync/tool flag bypasses admission. Only reassignment of this departing member's existing work
     * is allowed; ordinary patch retains lifecycle admission and its own receipt.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    WorkTask handoverForOffboarding(UUID farm,UUID id,long expectedVersion,UUID fromMembership,UUID toMembership) {
        UUID actor=guard.lock(farm,true);
        var before=requireCurrentTaskAccess(farm,id);
        available(before.version()==expectedVersion,"Work task version conflict");
        available(before.assignedMembershipId().equals(fromMembership),"Task is not assigned to the departing worker");
        valid(toMembership!=null&&!toMembership.equals(fromMembership),"A different handover worker is required");
        return patchLocked(before,actor,new PatchRequest(expectedVersion,null,null,false,null,null,null,toMembership));
    }
    private WorkTask patchLocked(WorkTask before,UUID actor,PatchRequest request) {
        UUID farm=before.farmId(),id=before.id();
        standalone(before);unfinished(before);
        var changes=new WorkTaskPatch();
        if(request.title()!=null)changes.title(request.title());
        if(request.descriptionPresent())changes.description(request.description());
        if(request.scheduledAt()!=null)changes.scheduledAt(request.scheduledAt());
        if(request.dueAt()!=null)changes.dueAt(request.dueAt());
        if(request.priority()!=null)changes.priority(request.priority());
        var scheduled=request.scheduledAt()==null?before.scheduledAt():request.scheduledAt();
        var due=request.dueAt()==null?before.dueAt():request.dueAt();valid(!due.isBefore(scheduled),"dueAt must not precede scheduledAt");
        if(request.assignedMembershipId()!=null&&!request.assignedMembershipId().equals(before.assignedMembershipId())) {
            policy.assignee(farm,request.assignedMembershipId());
            changes.assignedMembershipId(request.assignedMembershipId()).status("PLANNED").progressPercent(0).progressNote(null).startedAt(null);
        }
        boolean timingChanged=(request.scheduledAt()!=null&&!request.scheduledAt().equals(before.scheduledAt()))
                ||(request.busyUntil()!=null&&!request.busyUntil().equals(before.plannedEndsAt()))
                ||(request.assignedMembershipId()!=null&&!request.assignedMembershipId().equals(before.assignedMembershipId()));
        if(timingChanged) {
            available(!tasks.awaitingReview(farm,id),"Handed-in work is reviewed before it is moved or given to another");
            tasks.clearBlocked(farm,id);
            var end=request.busyUntil()==null?before.plannedEndsAt():request.busyUntil();
            valid(end!=null,"Explicit busyUntil is required to replan legacy work");
            Window window=new Window(scheduled,end);
            UUID member=request.assignedMembershipId()==null?before.assignedMembershipId():request.assignedMembershipId();
            var plan=timeService.planStandaloneAssignment(farm,id,member,window,null);
            var slot=times.reserveStandaloneSlot(plan,window);
            changes.timeSlotId(slot.id()).timingState(TimingState.RESERVED).plannedStartsAt(window.startsAt()).plannedEndsAt(window.endsAt()).timePlanVersion(plan.version());
        }
        var result=save(before,changes,actor,"UPDATE");
        if(!result.assignedMembershipId().equals(before.assignedMembershipId())) {
            scopes.touch(farm,before.assignedMembershipId());scopes.touch(farm,result.assignedMembershipId());notifications.assigned(farm,id);
        }
        return result;
    }
    public WorkTask start(UUID farm,UUID id,String key,VersionRequest request) {
        return command(farm,id,key,false,"POST","/start",request,request.expectedVersion(),(before,actor)->{
            available(before.status().equals("PLANNED"),"Only planned work can start");
            // A worker opens work under review from half an hour before its time (the field app shows "Mở lúc").
            available(tenant.getRole()==FarmRole.FARM_OWNER||before.scheduledAt()==null||!tasks.reviewed(farm,id)
                    ||!clock.now().isBefore(before.scheduledAt().minus(EARLY_START)),"This work opens 30 minutes before its time");
            return save(before,new WorkTaskPatch().status("IN_PROGRESS").progressPercent(0).startedAt(clock.now()),actor,"START");
        });
    }
    public WorkTask progress(UUID farm,UUID id,String key,ProgressRequest request) {
        return command(farm,id,key,false,"PATCH","/progress",request,request.expectedVersion(),(before,actor)->{
            available(before.status().equals("IN_PROGRESS"),"Work must be in progress");
            available(request.progressPercent()>=before.progressPercent(),"Progress cannot decrease");
            return save(before,new WorkTaskPatch().progressPercent(request.progressPercent()).progressNote(request.progressNote()),actor,"PROGRESS");
        });
    }
    public WorkTask complete(UUID farm,UUID id,String key,CompleteRequest request) {
        return command(farm,id,key,false,"POST","/complete",request,request.expectedVersion(),(before,actor)->{
            standalone(before);available(before.status().equals("IN_PROGRESS"),"Work must be in progress");
            available(tenant.getRole()==FarmRole.FARM_OWNER||!tasks.reviewed(farm,id),"Hand this task in for review");
            var changes=new WorkTaskPatch().status("COMPLETED").progressPercent(100).result(request.result()).completedAt(clock.now());
            changes.merge(timeService.timingChanges(before,"COMPLETED",before.assignedMembershipId(),before.scheduledAt(),false));
            var result=save(before,changes,actor,"COMPLETE");
            notifications.completed(farm,id,actor);return result;
        });
    }
    /**
     * Work done in one go by its assignee and handed in at once (a re-check of a cow's readings): a planned task starts
     * as it is handed in. The caller holds the farm lock; started work is left alone.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public void startForHandIn(UUID farm,UUID id,UUID actor) {
        var before=tasks.get(farm,id);
        if(!before.status().equals("PLANNED"))return;
        save(before,new WorkTaskPatch().status("IN_PROGRESS").progressPercent(0).startedAt(clock.now()),actor,"START");
    }
    /**
     * Acceptance: a handed-in task the review accepted completes at the time it was handed in. The caller holds the
     * farm lock and records the review; the completion is audited and synced like any other.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask completeAccepted(UUID farm,UUID id,UUID actor,java.time.LocalDateTime handedInAt) {
        var before=tasks.get(farm,id);
        standalone(before);available(before.status().equals("IN_PROGRESS"),"Work must be in progress");
        var changes=new WorkTaskPatch().status("COMPLETED").progressPercent(100).completedAt(handedInAt);
        changes.merge(timeService.timingChanges(before,"COMPLETED",before.assignedMembershipId(),before.scheduledAt(),false));
        var result=save(before,changes,actor,"COMPLETE");
        notifications.completed(farm,id,actor);return result;
    }
    /**
     * Work voided by the review it belonged to (a cow's readings on a sale run done again): cancelled although handed
     * in, saying why. The caller holds the farm lock and records the review; cancelled work is never charged late.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask cancelVoided(UUID farm,UUID id,UUID actor,String reason) {
        var before=tasks.get(farm,id);
        standalone(before);unfinished(before);
        var changes=new WorkTaskPatch().status("CANCELLED").cancellationReason(reason);
        changes.merge(timeService.timingChanges(before,"CANCELLED",before.assignedMembershipId(),before.scheduledAt(),false));
        return save(before,changes,actor,"CANCEL");
    }
    public WorkTask cancel(UUID farm,UUID id,String key,CancelRequest request) {
        return command(farm,id,key,true,"POST","/cancel",request,request.expectedVersion(),(before,actor)->{
            standalone(before);unfinished(before);
            available(!tasks.awaitingReview(farm,id),"Handed-in work is reviewed before it is cancelled");
            var changes=new WorkTaskPatch().status("CANCELLED").cancellationReason(request.reason());
            changes.merge(timeService.timingChanges(before,"CANCELLED",before.assignedMembershipId(),before.scheduledAt(),false));
            return save(before,changes,actor,"CANCEL");
        });
    }
    private WorkTask command(UUID farm,UUID id,String key,boolean owner,String method,String suffix,Object request,long version,
                             BiFunction<WorkTask,UUID,WorkTask> action) {
        UUID actor=guard.lock(farm,owner);var before=requireCurrentTaskAccess(farm,id);
        return guard.execute(farm,owner,method,"/work-tasks/"+id+suffix,key,request,WorkTask.class,()->{
            available(before.version()==version,"Work task version conflict");return action.apply(before,actor);
        });
    }
    private WorkTask save(WorkTask before,WorkTaskPatch changes,UUID actor,String action) {
        var result=tasks.update(before.farmId(),before,changes);
        operations.audit(before.farmId(),actor,action,WORK_TASK,before.id(),auditJson.writeValueAsString(Map.of("before",before,"after",result)));
        sync.workTask(actor,result);return result;
    }
    private void standalone(WorkTask task) { available(task.sourceType()==SourceType.STANDALONE,"Use the source business API for this task"); }
    private void unfinished(WorkTask task) { available(task.status().equals("PLANNED")||task.status().equals("IN_PROGRESS"),"Terminal work is immutable"); }
}
