package com.smartcattle.core_service.domain.operations.care;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.care.CareDtos.*;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.shared.*;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;

@Service @RequiredArgsConstructor
public class CareService {
    private final FarmCommandGuard guard;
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
            repo.insertCareSchedule(farm,id,actor,new CareScheduleWrite(r.barnId(),r.cattleId(),r.taskContent().trim(),r.scheduledAt(),r.priority(),r.assignedMembershipId()));
            times.planSourceAssignment(farm,new SourceRef(SourceType.CARE,id),r.assignedMembershipId(),
                    WorkTimeService.sourceRule(r.scheduledAt().toLocalDate(),r.scheduledAt().toLocalDate(),r.scheduledAt().toLocalTime(),r.durationMinutes(),false),0L);
            if(r.assignedMembershipId()!=null)scopeVersions.touch(farm,r.assignedMembershipId());
            repo.audit(farm,actor,"CREATE",CARE_SCHEDULE,id,null);work.occurrence(farm,id,false,r.scheduledAt(),r.assignedMembershipId(),actor,"PLANNED",true);
            var row=repo.getCareSchedule(farm,id);sync.careSchedule(actor,row);return row;
        });
    }
    @Transactional public CareSchedule patchSchedule(UUID farm,UUID id,String key,SchedulePatch r) {
        return guard.execute(farm,true,"PATCH","/care-schedules/"+id,key,r,CareSchedule.class,()->{
            var old=repo.getCareSchedule(farm,id);UUID actor=guard.authorize(farm,true);
            available(old.status()!=ScheduleStatus.CANCELLED&&old.status()!=ScheduleStatus.COMPLETED,"Terminal care schedule is immutable");
            valid(r.status()==null||r.status()==ScheduleStatus.CANCELLED,"Only cancellation is client-controlled");
            if(r.status()==ScheduleStatus.CANCELLED) {
                valid(r.barnId()==null&&r.cattleId()==null&&r.taskContent()==null&&r.scheduledAt()==null&&r.priority()==null&&r.assignedMembershipId()==null&&r.durationMinutes()==null&&r.expectedTimePlanVersion()==null,"Cancellation cannot include schedule edits");
                repo.updateCareScheduleStatus(farm,id,ScheduleStatus.CANCELLED);work.cancelPending(farm,id,false,actor);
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
                repo.updateCareSchedule(farm,id,new CareScheduleWrite(barn,cattle,content,at,r.priority()==null?old.priority():r.priority(),assignee));
                if(!Objects.equals(old.assignedMembershipId(),assignee)) {
                    if(old.assignedMembershipId()!=null)scopeVersions.touch(farm,old.assignedMembershipId());
                    if(assignee!=null)scopeVersions.touch(farm,assignee);
                }
                if(!old.scheduledAt().equals(at))work.cancelPending(farm,id,false,actor);
                work.occurrence(farm,id,false,at,assignee,actor,"PLANNED",timeChanged);
            }
            repo.audit(farm,actor,r.status()==null?"UPDATE":"CANCEL",CARE_SCHEDULE,id,null);
            var row=repo.getCareSchedule(farm,id);sync.careSchedule(actor,row);return row;
        });
    }
    @Transactional public CareRecord createRecord(UUID farm,String key,RecordRequest r) {
        return guard.execute(farm,false,"POST","/care-records",key,r,CareRecord.class,()->{
            policy.scope(farm,r.barnId(),r.cattleId(),true);policy.actual(r.performedAt());
            if(r.cattleId()!=null)
                valid(!r.performedAt().toLocalDate().isBefore(repo.cattleEntryDate(farm,r.cattleId())),"Actual event precedes intake");
            CareSchedule schedule=null;
            if(r.scheduleId()!=null) {
                schedule=repo.getCareSchedule(farm,r.scheduleId());policy.executor(schedule.assignedMembershipId());
                available(schedule.status()==ScheduleStatus.PLANNED||schedule.status()==ScheduleStatus.IN_PROGRESS,"Care schedule is not active");
                valid(Objects.equals(schedule.barnId(),r.barnId())&&Objects.equals(schedule.cattleId(),r.cattleId()),"Care schedule scope mismatch");
                valid(!r.performedAt().isBefore(schedule.scheduledAt()),"Result cannot precede occurrence");policy.assignee(farm,schedule.assignedMembershipId());
            }
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insertCareRecord(farm,id,actor,new CareRecordWrite(r.barnId(),r.cattleId(),r.scheduleId(),r.performedAt(),r.content().trim(),r.result().trim(),r.note()));
            repo.audit(farm,actor,"CREATE",CARE_RECORD,id,null);
            if(schedule!=null) {
                repo.updateCareScheduleStatus(farm,schedule.id(),ScheduleStatus.COMPLETED);
                repo.audit(farm,actor,"RESULT_RECORDED",CARE_SCHEDULE,schedule.id(),id.toString());
                sync.careSchedule(actor,repo.getCareSchedule(farm,schedule.id()));
                work.occurrence(farm,schedule.id(),false,schedule.scheduledAt(),schedule.assignedMembershipId(),actor,"COMPLETED");
            }
            var row=repo.getCareRecord(farm,id);sync.careRecord(actor,row);return row;
        });
    }
    @Transactional(readOnly=true) public PageResponse<CareSchedule> schedules(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listCareSchedules(farm,page,size,tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId());
    }
    @Transactional(readOnly=true) public CareSchedule getSchedule(UUID farm,UUID id) {
        guard.authorize(farm,false);var row=repo.getCareSchedule(farm,id);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!tenant.getMembershipId().equals(row.assignedMembershipId()))throw new OperationsNotFoundException();
        return row;
    }
    @Transactional(readOnly=true) public PageResponse<CareRecord> records(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listCareRecords(farm,page,size);
    }
    @Transactional(readOnly=true) public CareRecord getRecord(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getCareRecord(farm,id);
    }
}
