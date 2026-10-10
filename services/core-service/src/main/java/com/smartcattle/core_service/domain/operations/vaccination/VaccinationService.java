package com.smartcattle.core_service.domain.operations.vaccination;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.health.HealthRepository;
import com.smartcattle.core_service.domain.operations.shared.*;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.*;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationExecutionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;

@Service @RequiredArgsConstructor
public class VaccinationService {
    private final OperationsRepository repo;
    private final VaccinationRepository vaccination;
    private final HealthRepository health;
    private final OperationsPolicy policy;
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final WorkService work;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopeVersions;
    private final VaccinationExecutionService execution;
    private final WorkTimeService times;

    @Transactional public VaccinationSchedule createSchedule(UUID farm,String key,ScheduleRequest r) {
        return guard.execute(farm,true,"POST","/vaccination-schedules",key,r,VaccinationSchedule.class,()->{
            valid(r.status()==null||r.status()==ScheduleStatus.PLANNED,"New schedule must be PLANNED");
            policy.assignee(farm,r.assignedMembershipId());
            var targets=vaccination.resolve(farm,r.targetScope(),r.barnId(),r.cattleIds());
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            repo.insert(VACCINATION_SCHEDULE,values("id",id,"farm_id",farm,"target_scope",r.targetScope().name(),"barn_id",r.barnId(),
                    "vaccine_name",r.vaccineName().trim(),"prevented_disease",r.preventedDisease().trim(),"planned_dosage",r.plannedDosage().trim(),
                    "scheduled_date",r.scheduledDate(),"assigned_membership_id",r.assignedMembershipId(),"status","PLANNED","created_by",actor));
            times.planSourceAssignment(farm,new SourceRef(SourceType.VACCINATION,id),r.assignedMembershipId(),
                    WorkTimeService.sourceRule(r.scheduledDate(),r.scheduledDate(),r.scheduledTime(),r.durationMinutes(),false),0L);
            if(r.assignedMembershipId()!=null)scopeVersions.touch(farm,r.assignedMembershipId());
            publishTargets(farm,actor,vaccination.refresh(farm,id,targets,null,actor));
            repo.audit(farm,actor,"CREATE",VACCINATION_SCHEDULE,id,null);
            return progress(farm,id,actor,true);
        });
    }
    @Transactional public VaccinationSchedule patchSchedule(UUID farm,UUID id,String key,SchedulePatch r) {
        return guard.execute(farm,true,"PATCH","/vaccination-schedules/"+id,key,r,VaccinationSchedule.class,()->{
            var old=repo.get(VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class);
            available(old.status()!=ScheduleStatus.CANCELLED,"Cancelled schedule cannot be changed");
            valid(r.status()==null||r.status()==ScheduleStatus.CANCELLED,"Schedule status is derived; only CANCELLED may be requested");
            String vaccine=text(r.vaccineName(),old.vaccineName()),disease=text(r.preventedDisease(),old.preventedDisease()),dosage=text(r.plannedDosage(),old.plannedDosage());
            if(vaccination.hasResults(farm,id))available(vaccine.equals(old.vaccineName())&&disease.equals(old.preventedDisease())&&dosage.equals(old.plannedDosage()),"Performed vaccine definition is immutable");
            var scope=r.targetScope()==null?old.targetScope():r.targetScope();
            UUID barn=r.barnId()==null?old.barnId():r.barnId();
            // Scope switches clear an inapplicable derived barn reference, not a null PATCH clear.
            if(scope!=TargetScope.BARN&&r.barnId()==null)barn=null;
            UUID assignee=r.assignedMembershipId()==null?old.assignedMembershipId():r.assignedMembershipId();
            // Cancelling may retain historical assignment to a now-inactive employee.
            // Explicit assignment requests still require the normal active-member checks.
            if(r.status()!=ScheduleStatus.CANCELLED||r.assignedMembershipId()!=null)policy.assignee(farm,assignee);
            boolean refresh=Boolean.TRUE.equals(r.refreshTargets())||r.targetScope()!=null||r.barnId()!=null||r.cattleIds()!=null||r.assignedMembershipId()!=null;
            List<UUID> desired=null;
            if(refresh) {
                var ids=r.cattleIds();
                if(scope==TargetScope.CATTLE&&ids==null)ids=vaccination.selected(farm,id);
                desired=vaccination.resolve(farm,scope,barn,ids);
            }
            UUID actor=guard.authorize(farm,true);
            var date=r.scheduledDate()==null?old.scheduledDate():r.scheduledDate();
            var time=r.scheduledTime()==null?old.scheduledTime():r.scheduledTime();
            Integer duration=r.durationMinutes()==null?old.durationMinutes():r.durationMinutes();
            boolean timeChanged=!Objects.equals(old.scheduledDate(),date)||!Objects.equals(old.scheduledTime(),time)
                    ||!Objects.equals(old.durationMinutes(),duration)||!Objects.equals(old.assignedMembershipId(),assignee);
            valid(r.status()!=ScheduleStatus.CANCELLED||!timeChanged,"Cancellation cannot include timing edits");
            if(timeChanged) {
                available(!vaccination.hasResults(farm,id),"Performed vaccination timing is immutable");
                times.planSourceAssignment(farm,new SourceRef(SourceType.VACCINATION,id),assignee,
                        WorkTimeService.sourceRule(date,date,time,duration,false),r.expectedTimePlanVersion());
            }
            if(desired!=null)publishTargets(farm,actor,vaccination.refresh(farm,id,desired,r.removalReason(),actor));
            repo.update(VACCINATION_SCHEDULE,farm,id,values("target_scope",scope.name(),"barn_id",barn,"vaccine_name",vaccine,"prevented_disease",disease,
                    "planned_dosage",dosage,"scheduled_date",r.scheduledDate()==null?old.scheduledDate():r.scheduledDate(),"assigned_membership_id",assignee,
                    "status",r.status()==null?old.status().name():r.status().name(),"updated_at",Timestamp.from(Instant.now())));
            if(!Objects.equals(old.assignedMembershipId(),assignee)) {
                if(old.assignedMembershipId()!=null)scopeVersions.touch(farm,old.assignedMembershipId());
                if(assignee!=null)scopeVersions.touch(farm,assignee);
            }
            repo.audit(farm,actor,"UPDATE",VACCINATION_SCHEDULE,id,r.removalReason());return progress(farm,id,actor,timeChanged);
        });
    }
    private static String text(String value,String old) {
        if(value==null)return old;valid(!value.isBlank(),"Schedule text must not be blank");return value.trim();
    }
    private VaccinationSchedule progress(UUID farm,UUID id,UUID actor) {
        return progress(farm,id,actor,false);
    }
    private VaccinationSchedule progress(UUID farm,UUID id,UUID actor,boolean explicitReplan) {
        var row=repo.get(VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class);
        var state=row.status()==ScheduleStatus.CANCELLED?ScheduleStatus.CANCELLED:vaccination.aggregate(farm,id);
        if(row.status()!=state) {
            repo.update(VACCINATION_SCHEDULE,farm,id,values("status",state.name(),"updated_at",Timestamp.from(Instant.now())));
            repo.audit(farm,actor,"VACCINATION_PROGRESS",VACCINATION_SCHEDULE,id,row.status()+" -> "+state);
        }
        work.vaccinationProgress(farm,id,row.scheduledDate().atTime(row.scheduledTime()==null?LocalTime.MIDNIGHT:row.scheduledTime()),row.assignedMembershipId(),actor,
                state==ScheduleStatus.CANCELLED?"CANCELLED":state==ScheduleStatus.COMPLETED?"COMPLETED":"PLANNED",explicitReplan);
        var finalRow=repo.get(VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class);sync.vaccinationSchedule(actor,finalRow);return finalRow;
    }
    @Transactional public VaccinationTarget patchTarget(UUID farm,UUID id,UUID target,String key,TargetPatch r) {
        return guard.execute(farm,false,"PATCH","/vaccination-schedules/"+id+"/targets/"+target,key,r,VaccinationTarget.class,()->{
            var schedule=repo.get(VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class);policy.executor(schedule.assignedMembershipId());
            available(schedule.status()!=ScheduleStatus.CANCELLED,"Schedule is cancelled");
            var row=repo.get(VACCINATION_TARGET,farm,target,VaccinationTarget.class);
            if(!row.scheduleId().equals(id))throw new OperationsNotFoundException();
            available(row.status()!=TargetStatus.COMPLETED,"Completed target is immutable");
            valid(r.status()!=TargetStatus.COMPLETED,"Only actual records complete targets");
            available(row.status()!=TargetStatus.SKIPPED||r.status()!=TargetStatus.POSTPONED,
                    "Skipped target must return to PENDING before postponement");
            valid(r.status()==TargetStatus.PENDING||(r.reason()!=null&&!r.reason().isBlank()),"Nonblank reason required");
            if(r.status()!=TargetStatus.SKIPPED) {
                available(row.selected(),"Owner must reselect a removed target before reopening");health.activeCattle(farm,row.cattleId());
            }
            UUID actor=guard.authorize(farm,false);
            repo.update(VACCINATION_TARGET,farm,target,values("status",r.status().name(),"reason",r.status()==TargetStatus.PENDING?null:r.reason().trim(),"updated_at",Timestamp.from(Instant.now())));
            repo.audit(farm,actor,"TARGET_STATUS",VACCINATION_TARGET,target,row.status()+" -> "+r.status());
            sync.vaccinationTarget(actor,repo.get(VACCINATION_TARGET,farm,target,VaccinationTarget.class));progress(farm,id,actor);
            return repo.get(VACCINATION_TARGET,farm,target,VaccinationTarget.class);
        });
    }
    @Transactional public VaccinationRecord createRecord(UUID farm,String key,RecordRequest r) {
        return guard.execute(farm,false,"POST","/vaccination-records",key,r,VaccinationRecord.class,()->{
            valid((r.scheduleId()==null)==(r.targetId()==null),"scheduleId and targetId must be supplied together");
            execution.checkRecord(farm,r);
            health.actualCattle(farm,r.cattleId(),r.vaccinatedAt());
            if(r.scheduleId()!=null) {
                var schedule=repo.get(VACCINATION_SCHEDULE,farm,r.scheduleId(),VaccinationSchedule.class);policy.executor(schedule.assignedMembershipId());
                available(schedule.status()!=ScheduleStatus.CANCELLED,"Schedule is cancelled");
                var target=repo.get(VACCINATION_TARGET,farm,r.targetId(),VaccinationTarget.class);
                valid(target.scheduleId().equals(r.scheduleId())&&target.cattleId().equals(r.cattleId()),"Target must match schedule and cattle");
                available(target.selected()&&(target.status()==TargetStatus.PENDING||target.status()==TargetStatus.POSTPONED),"Target must be pending or postponed; completed results cannot repeat");
                valid(schedule.vaccineName().equals(r.vaccineName().trim()),"Vaccine must match schedule");
            }
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insert(VACCINATION_RECORD,values("id",id,"farm_id",farm,"cattle_id",r.cattleId(),"schedule_id",r.scheduleId(),"target_id",r.targetId(),
                    "vaccine_name",r.vaccineName().trim(),"dosage",r.dosage().trim(),"vaccinated_at",r.vaccinatedAt(),"vaccine_lot",r.vaccineLot(),"reaction",r.reaction(),"note",r.note(),"created_by",actor,"execution_session_id",r.executionSessionId()));
            execution.recordCreated(farm,actor,id,r.executionSessionId());
            if(r.targetId()!=null) {
                repo.update(VACCINATION_TARGET,farm,r.targetId(),values("status","COMPLETED","updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"COMPLETED",VACCINATION_TARGET,r.targetId(),"Actual "+id);progress(farm,r.scheduleId(),actor);
                sync.vaccinationTarget(actor,repo.get(VACCINATION_TARGET,farm,r.targetId(),VaccinationTarget.class));
            }
            repo.audit(farm,actor,"CREATE",VACCINATION_RECORD,id,null);
            var row=repo.get(VACCINATION_RECORD,farm,id,VaccinationRecord.class);sync.vaccinationRecord(actor,row);return row;
        });
    }
    private void publishTargets(UUID farm,UUID actor,List<UUID> ids) {
        for(UUID id:ids)sync.vaccinationTarget(actor,repo.get(VACCINATION_TARGET,farm,id,VaccinationTarget.class));
    }
    @Transactional(readOnly=true) public VaccinationSchedule getSchedule(UUID farm,UUID id) {
        guard.authorize(farm,false);var row=repo.get(VACCINATION_SCHEDULE,farm,id,VaccinationSchedule.class);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!Objects.equals(row.assignedMembershipId(),tenant.getMembershipId()))throw new OperationsNotFoundException();return row;
    }
    @Transactional(readOnly=true) public PageResponse<VaccinationSchedule> schedules(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.list(VACCINATION_SCHEDULE,farm,page,size,tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId(),VaccinationSchedule.class);
    }
    @Transactional(readOnly=true) public PageResponse<VaccinationTarget> targets(UUID farm,UUID id,int page,int size) {
        getSchedule(farm,id);return vaccination.targets(farm,id,page,size);
    }
    @Transactional(readOnly=true) public VaccinationRecord getRecord(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.get(VACCINATION_RECORD,farm,id,VaccinationRecord.class);
    }
    @Transactional(readOnly=true) public PageResponse<VaccinationRecord> records(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.list(VACCINATION_RECORD,farm,page,size,null,VaccinationRecord.class);
    }
}
