package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.ProgressRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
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
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkTaskLifecycleService {
    private final WorkTaskRepository tasks;
    private final OperationsRepository operations;
    private final OperationsPolicy policy;
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final JdbcTemplate jdbc;
    private final OperationsClock clock;
    private final WorkNotificationRepository notifications;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopes;
    private final JsonMapper auditJson=JsonMapper.builder().build();

    public WorkTask create(UUID farm,String key,CreateRequest request) {
        return guard.execute(farm,true,"POST","/work-tasks",key,request,WorkTask.class,()->{
            UUID actor=guard.authorize(farm,true),id=UUID.randomUUID();policy.assignee(farm,request.assignedMembershipId());
            operations.insert(WORK_TASK,values("id",id,"farm_id",farm,"title",request.title(),"description",request.description(),
                    "scheduled_at",request.scheduledAt(),"due_at",request.dueAt(),"priority",request.priority().name(),
                    "assigned_membership_id",request.assignedMembershipId(),"status","PLANNED","created_by",actor));
            scopes.touch(farm,request.assignedMembershipId());var result=tasks.get(farm,id);
            operations.audit(farm,actor,"CREATE",WORK_TASK,id,auditJson.writeValueAsString(Map.of("after",result)));
            notifications.assigned(farm,id);sync.workTask(actor,result);return result;
        });
    }
    /** Caller holds the farm lock; checked before BOTH HTTP and sync receipt reads. */
    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask requireCurrentTaskAccess(UUID farm,UUID id) {
        UUID actor=guard.authorize(farm,false);
        var role=jdbc.queryForObject("""
                select m.farm_role from farm_memberships m join users u on u.id=m.user_id
                join farms f on f.id=m.farm_id where m.farm_id=? and m.user_id=?
                and m.status='ACTIVE' and u.enabled=true and f.status='ACTIVE'
                """,String.class,farm,actor);
        var task=tasks.get(farm,id);
        if(!FarmRole.FARM_OWNER.name().equals(role)&&!task.assignedMembershipId().equals(tenant.getMembershipId()))
            throw new OperationsNotFoundException();
        return task;
    }
    public WorkTask patch(UUID farm,UUID id,String key,PatchRequest request) {
        return command(farm,id,key,true,"PATCH","",request,request.expectedVersion(),(before,actor)->{
            standalone(before);unfinished(before);
            var changes=values();
            if(request.title()!=null)changes.put("title",request.title());
            if(request.descriptionPresent())changes.put("description",request.description());
            if(request.scheduledAt()!=null)changes.put("scheduled_at",request.scheduledAt());
            if(request.dueAt()!=null)changes.put("due_at",request.dueAt());
            if(request.priority()!=null)changes.put("priority",request.priority().name());
            var scheduled=request.scheduledAt()==null?before.scheduledAt():request.scheduledAt();
            var due=request.dueAt()==null?before.dueAt():request.dueAt();valid(!due.isBefore(scheduled),"dueAt must not precede scheduledAt");
            if(request.assignedMembershipId()!=null&&!request.assignedMembershipId().equals(before.assignedMembershipId())) {
                policy.assignee(farm,request.assignedMembershipId());
                changes.putAll(values("assigned_membership_id",request.assignedMembershipId(),"status","PLANNED","progress_percent",0,"progress_note",null,"started_at",null));
            }
            var result=save(before,changes,actor,"UPDATE");
            if(!result.assignedMembershipId().equals(before.assignedMembershipId())) {
                scopes.touch(farm,before.assignedMembershipId());scopes.touch(farm,result.assignedMembershipId());notifications.assigned(farm,id);
            }
            return result;
        });
    }
    public WorkTask start(UUID farm,UUID id,String key,VersionRequest request) {
        return command(farm,id,key,false,"POST","/start",request,request.expectedVersion(),(before,actor)->{
            available(before.status().equals("PLANNED"),"Only planned work can start");
            return save(before,values("status","IN_PROGRESS","progress_percent",0,"started_at",clock.now()),actor,"START");
        });
    }
    public WorkTask progress(UUID farm,UUID id,String key,ProgressRequest request) {
        return command(farm,id,key,false,"PATCH","/progress",request,request.expectedVersion(),(before,actor)->{
            available(before.status().equals("IN_PROGRESS"),"Work must be in progress");
            available(request.progressPercent()>=before.progressPercent(),"Progress cannot decrease");
            return save(before,values("progress_percent",request.progressPercent(),"progress_note",request.progressNote()),actor,"PROGRESS");
        });
    }
    public WorkTask complete(UUID farm,UUID id,String key,CompleteRequest request) {
        return command(farm,id,key,false,"POST","/complete",request,request.expectedVersion(),(before,actor)->{
            standalone(before);available(before.status().equals("IN_PROGRESS"),"Work must be in progress");
            var result=save(before,values("status","COMPLETED","progress_percent",100,"result",request.result(),"completed_at",clock.now()),actor,"COMPLETE");
            notifications.completed(farm,id,actor);return result;
        });
    }
    public WorkTask cancel(UUID farm,UUID id,String key,CancelRequest request) {
        return command(farm,id,key,true,"POST","/cancel",request,request.expectedVersion(),(before,actor)->{
            standalone(before);unfinished(before);
            return save(before,values("status","CANCELLED","cancellation_reason",request.reason()),actor,"CANCEL");
        });
    }
    private WorkTask command(UUID farm,UUID id,String key,boolean owner,String method,String suffix,Object request,long version,
                             BiFunction<WorkTask,UUID,WorkTask> action) {
        UUID actor=guard.lock(farm,owner);var before=requireCurrentTaskAccess(farm,id);
        return guard.execute(farm,owner,method,"/work-tasks/"+id+suffix,key,request,WorkTask.class,()->{
            available(before.version()==version,"Work task version conflict");return action.apply(before,actor);
        });
    }
    private WorkTask save(WorkTask before,Map<String,Object> changes,UUID actor,String action) {
        var result=tasks.update(before.farmId(),before,changes);
        operations.audit(before.farmId(),actor,action,WORK_TASK,before.id(),auditJson.writeValueAsString(Map.of("before",before,"after",result)));
        sync.workTask(actor,result);return result;
    }
    private void standalone(WorkTask task) { available(task.sourceType()==SourceType.STANDALONE,"Use the source business API for this task"); }
    private void unfinished(WorkTask task) { available(task.status().equals("PLANNED")||task.status().equals("IN_PROGRESS"),"Terminal work is immutable"); }
}
