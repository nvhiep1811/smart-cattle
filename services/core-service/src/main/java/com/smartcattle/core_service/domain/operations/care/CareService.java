package com.smartcattle.core_service.domain.operations.care;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.care.CareDtos.*;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.shared.*;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import java.sql.Timestamp;

@Service @RequiredArgsConstructor
public class CareService {
    private final CattleCommandGuard guard;
    private final OperationsRepository repo;
    private final OperationsPolicy policy;
    private final OperationsClock clock;
    private final WorkService work;
    private final TenantContext tenant;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopeVersions;
    private final WorkTimeService times;
    @Transactional public CareSchedule createSchedule(UUID farm,String key,ScheduleRequest r) {
        return guard.execute(farm,true,"POST","/care-schedules",key,r,CareSchedule.class,()->{
            policy.scope(farm,r.barnId(),r.cattleId(),true);policy.assignee(farm,r.assignedMembershipId());
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            repo.insert(CARE_SCHEDULE,values("id",id,"farm_id",farm,"barn_id",r.barnId(),"cattle_id",r.cattleId(),"task_content",r.taskContent().trim(),
                    "scheduled_at",r.scheduledAt(),"priority",r.priority().name(),"assigned_membership_id",r.assignedMembershipId(),"status","PLANNED","created_by",actor));
            times.planSourceAssignment(farm,new SourceRef(SourceType.CARE,id),r.assignedMembershipId(),
                    WorkTimeService.sourceRule(r.scheduledAt().toLocalDate(),r.scheduledAt().toLocalDate(),r.scheduledAt().toLocalTime(),r.durationMinutes(),false),0L);
            if(r.assignedMembershipId()!=null)scopeVersions.touch(farm,r.assignedMembershipId());
            repo.audit(farm,actor,"CREATE",CARE_SCHEDULE,id,null);work.occurrence(farm,id,false,r.scheduledAt(),r.assignedMembershipId(),actor,"PLANNED",true);
            var row=repo.get(CARE_SCHEDULE,farm,id,CareSchedule.class);sync.careSchedule(actor,row);return row;
        });
    }
    @Transactional public CareSchedule patchSchedule(UUID farm,UUID id,String key,SchedulePatch r) {
        return guard.execute(farm,true,"PATCH","/care-schedules/"+id,key,r,CareSchedule.class,()->{
            var old=repo.get(CARE_SCHEDULE,farm,id,CareSchedule.class);UUID actor=guard.authorize(farm,true);
            available(old.status()!=ScheduleStatus.CANCELLED&&old.status()!=ScheduleStatus.COMPLETED,"Terminal care schedule is immutable");
            valid(r.status()==null||r.status()==ScheduleStatus.CANCELLED,"Only cancellation is client-controlled");
            if(r.status()==ScheduleStatus.CANCELLED) {
                valid(r.barnId()==null&&r.cattleId()==null&&r.taskContent()==null&&r.scheduledAt()==null&&r.priority()==null&&r.assignedMembershipId()==null&&r.durationMinutes()==null&&r.expectedTimePlanVersion()==null,"Cancellation cannot include schedule edits");
                repo.update(CARE_SCHEDULE,farm,id,values("status","CANCELLED","updated_at",Timestamp.from(Instant.now())));work.cancelPending(farm,id,false,actor);
            } else {
                available(old.scheduledAt().isAfter(clock.now()),"Only future unused schedules can be edited");
                valid(!(r.barnId()!=null&&r.cattleId()!=null),"Exactly one scope");
                UUID barn=r.barnId()!=null?r.barnId():r.cattleId()!=null?null:old.barnId();
                UUID cattle=r.cattleId()!=null?r.cattleId():r.barnId()!=null?null:old.cattleId();
                UUID assignee=r.assignedMembershipId()==null?old.assignedMembershipId():r.assignedMembershipId();
                var at=r.scheduledAt()==null?old.scheduledAt():r.scheduledAt();String content=r.taskContent()==null?old.taskContent():r.taskContent().trim();
                valid(at.isAfter(clock.now())&&!content.isBlank(),"Edited schedule must remain future and nonblank");
                policy.scope(farm,barn,cattle,true);policy.assignee(farm,assignee);
                Integer duration=r.durationMinutes()==null?old.durationMinutes():r.durationMinutes();
                boolean timeChanged=!Objects.equals(old.scheduledAt(),at)||!Objects.equals(old.assignedMembershipId(),assignee)||!Objects.equals(old.durationMinutes(),duration);
                if(timeChanged)
                    times.planSourceAssignment(farm,new SourceRef(SourceType.CARE,id),assignee,
                            WorkTimeService.sourceRule(at.toLocalDate(),at.toLocalDate(),at.toLocalTime(),duration,false),r.expectedTimePlanVersion());
                repo.update(CARE_SCHEDULE,farm,id,values("barn_id",barn,"cattle_id",cattle,"task_content",content,"scheduled_at",at,
                        "priority",r.priority()==null?old.priority().name():r.priority().name(),"assigned_membership_id",assignee,"updated_at",Timestamp.from(Instant.now())));
                if(!Objects.equals(old.assignedMembershipId(),assignee)) {
                    if(old.assignedMembershipId()!=null)scopeVersions.touch(farm,old.assignedMembershipId());
                    if(assignee!=null)scopeVersions.touch(farm,assignee);
                }
                if(!old.scheduledAt().equals(at))work.cancelPending(farm,id,false,actor);
                work.occurrence(farm,id,false,at,assignee,actor,"PLANNED",timeChanged);
            }
            repo.audit(farm,actor,r.status()==null?"UPDATE":"CANCEL",CARE_SCHEDULE,id,null);
            var row=repo.get(CARE_SCHEDULE,farm,id,CareSchedule.class);sync.careSchedule(actor,row);return row;
        });
    }
    @Transactional public CareRecord createRecord(UUID farm,String key,RecordRequest r) {
        return guard.execute(farm,false,"POST","/care-records",key,r,CareRecord.class,()->{
            policy.scope(farm,r.barnId(),r.cattleId(),true);policy.actual(r.performedAt());
            if(r.cattleId()!=null)
                valid(!r.performedAt().toLocalDate().isBefore(repo.cattleEntryDate(farm,r.cattleId())),"Actual event precedes intake");
            CareSchedule schedule=null;
            if(r.scheduleId()!=null) {
                schedule=repo.get(CARE_SCHEDULE,farm,r.scheduleId(),CareSchedule.class);policy.executor(schedule.assignedMembershipId());
                available(schedule.status()==ScheduleStatus.PLANNED||schedule.status()==ScheduleStatus.IN_PROGRESS,"Care schedule is not active");
                valid(Objects.equals(schedule.barnId(),r.barnId())&&Objects.equals(schedule.cattleId(),r.cattleId()),"Care schedule scope mismatch");
                valid(!r.performedAt().isBefore(schedule.scheduledAt()),"Result cannot precede occurrence");policy.assignee(farm,schedule.assignedMembershipId());
            }
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insert(CARE_RECORD,values("id",id,"farm_id",farm,"barn_id",r.barnId(),"cattle_id",r.cattleId(),"schedule_id",r.scheduleId(),
                    "performed_at",r.performedAt(),"content",r.content().trim(),"result",r.result().trim(),"note",r.note(),"created_by",actor));
            repo.audit(farm,actor,"CREATE",CARE_RECORD,id,null);
            if(schedule!=null) {
                repo.update(CARE_SCHEDULE,farm,schedule.id(),values("status","COMPLETED","updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"RESULT_RECORDED",CARE_SCHEDULE,schedule.id(),id.toString());
                sync.careSchedule(actor,repo.get(CARE_SCHEDULE,farm,schedule.id(),CareSchedule.class));
                work.occurrence(farm,schedule.id(),false,schedule.scheduledAt(),schedule.assignedMembershipId(),actor,"COMPLETED");
            }
            var row=repo.get(CARE_RECORD,farm,id,CareRecord.class);sync.careRecord(actor,row);return row;
        });
    }
    @Transactional(readOnly=true) public PageResponse<CareSchedule> schedules(UUID farm,int page,int size) {
        return list(farm,page,size,CARE_SCHEDULE,CareSchedule.class);
    }
    @Transactional(readOnly=true) public CareSchedule getSchedule(UUID farm,UUID id) {
        return get(farm,id,CARE_SCHEDULE,CareSchedule.class);
    }
    @Transactional(readOnly=true) public PageResponse<CareRecord> records(UUID farm,int page,int size) {
        return list(farm,page,size,CARE_RECORD,CareRecord.class);
    }
    @Transactional(readOnly=true) public CareRecord getRecord(UUID farm,UUID id) {
        return get(farm,id,CARE_RECORD,CareRecord.class);
    }
    @Transactional(readOnly=true) public <T> T get(UUID farm,UUID id,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);T result=repo.get(table,farm,id,type);
        if(table==CARE_SCHEDULE && tenant.getRole()!=FarmRole.FARM_OWNER
                && !tenant.getMembershipId().equals(((CareSchedule)result).assignedMembershipId()))throw new OperationsNotFoundException();
        return result;
    }
    @Transactional(readOnly=true) public <T> PageResponse<T> list(UUID farm,int page,int size,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);
        UUID assignee=table==CARE_SCHEDULE && tenant.getRole()!=FarmRole.FARM_OWNER?tenant.getMembershipId():null;
        return repo.list(table,farm,page,size,assignee,type);
    }
}
