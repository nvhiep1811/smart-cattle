package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
import com.smartcattle.core_service.domain.operations.shared.*;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import java.time.*;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.math.BigDecimal;
import java.sql.Timestamp;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationService;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;

@Service @RequiredArgsConstructor
public class FeedService {
    private final CattleCommandGuard guard;
    private final OperationsRepository repo;
    private final OperationsPolicy policy;
    private final OperationsClock clock;
    private final WorkService work;
    private final FeedRepository feeds;
    private final TenantContext tenant;
    private final SourceExpenseService expenses;
    private final FeedConfirmationService confirmations;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopeVersions;
    private final WorkTimeService times;

    @Transactional public FeedType createType(UUID farm,String key,TypeRequest r) {
        return guard.execute(farm,true,"POST","/feed-types",key,r,FeedType.class,()->{
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            var conversion=r.kgPerUnit();
            if(r.unit().trim().equalsIgnoreCase("kg")) {
                valid(conversion==null||conversion.compareTo(BigDecimal.ONE)==0,"kgPerUnit for kg must be 1");
                conversion=BigDecimal.ONE;
            }
            repo.insert(FEED_TYPE,values("id",id,"farm_id",farm,"name",r.name().trim(),"unit",r.unit().trim(),"kg_per_unit",conversion,"reference_price",r.referencePrice(),"status",r.status()==null?"ACTIVE":r.status().name()));
            repo.audit(farm,actor,"CREATE",FEED_TYPE,id,null);
            var row=repo.get(FEED_TYPE,farm,id,FeedType.class);sync.feedType(actor,row);return row;
        });
    }
    @Transactional public FeedType patchType(UUID farm,UUID id,String key,TypePatch r) {
        return guard.execute(farm,true,"PATCH","/feed-types/"+id,key,r,FeedType.class,()->{
            var old=repo.get(FEED_TYPE,farm,id,FeedType.class);
            String name=r.name()==null?old.name():r.name().trim(),unit=r.unit()==null?old.unit():r.unit().trim();
            valid(!name.isBlank()&&!unit.isBlank(),"Name and unit must not be blank");
            boolean unitChanged=!unit.equals(old.unit());
            var conversion=r.kgPerUnit()==null?old.kgPerUnit():r.kgPerUnit();
            if(unitChanged) {
                available(!feeds.typeReferenced(farm,id),"Unit cannot change after a schedule or log references the feed type");
                valid(r.referencePrice()!=null,"Changing unit requires an explicit new referencePrice");
                // A missing conversion for a new unit means unknown, never the prior unit's factor.
                conversion=r.kgPerUnit();
            }
            if(unit.equalsIgnoreCase("kg")) {
                valid(conversion==null||conversion.compareTo(BigDecimal.ONE)==0,"kgPerUnit for kg must be 1");
                conversion=BigDecimal.ONE;
            }
            repo.update(FEED_TYPE,farm,id,values("name",name,"unit",unit,"kg_per_unit",conversion,
                    "reference_price",r.referencePrice()==null?old.referencePrice():r.referencePrice(),"status",r.status()==null?old.status().name():r.status().name(),"updated_at",Timestamp.from(Instant.now())));
            UUID actor=guard.authorize(farm,true);repo.audit(farm,actor,"UPDATE",FEED_TYPE,id,null);
            var row=repo.get(FEED_TYPE,farm,id,FeedType.class);sync.feedType(actor,row);return row;
        });
    }
    private FeedType activeType(UUID farm,UUID id) {var f=repo.get(FEED_TYPE,farm,id,FeedType.class);available(f.status()==FeedStatus.ACTIVE,"Feed type inactive");return f;}
    private void validateSchedule(UUID farm,ScheduleRequest r) {
        policy.scope(farm,r.barnId(),r.productionBatchId(),false);activeType(farm,r.feedTypeId());policy.assignee(farm,r.assignedMembershipId());
        valid(r.endDate()==null||!r.endDate().isBefore(r.startDate()),"Invalid date range");
        valid(r.frequency()!=Frequency.ONCE||r.startDate().equals(r.endDate()),"ONCE requires equal start/end date");
    }
    private Map<String,Object> scheduleValues(ScheduleRequest r) {
        return values("barn_id",r.barnId(),"production_batch_id",r.productionBatchId(),"feed_type_id",r.feedTypeId(),"planned_quantity",r.plannedQuantity(),
                "scheduled_time",r.scheduledTime(),"start_date",r.startDate(),"end_date",r.endDate(),"frequency",r.frequency().name(),"assigned_membership_id",r.assignedMembershipId());
    }
    @Transactional public FeedSchedule createSchedule(UUID farm,String key,ScheduleRequest r) {
        return guard.execute(farm,true,"POST","/feeding-schedules",key,r,FeedSchedule.class,()->{
            validateSchedule(farm,r);UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            var v=scheduleValues(r);v.putAll(values("id",id,"farm_id",farm,"created_by",actor,"status","PLANNED"));repo.insert(FEED_SCHEDULE,v);
            times.planSourceAssignment(farm,new SourceRef(SourceType.FEEDING,id),r.assignedMembershipId(),
                    WorkTimeService.sourceRule(r.startDate(),r.endDate(),r.scheduledTime(),r.durationMinutes(),r.frequency()==Frequency.DAILY),0L);
            if(r.assignedMembershipId()!=null)scopeVersions.touch(farm,r.assignedMembershipId());
            repo.audit(farm,actor,"CREATE",FEED_SCHEDULE,id,null);
            work.occurrence(farm,id,true,r.startDate().atTime(r.scheduledTime()),r.assignedMembershipId(),actor,"PLANNED",true);
            var row=repo.get(FEED_SCHEDULE,farm,id,FeedSchedule.class);sync.feedingSchedule(actor,row);return row;
        });
    }
    @Transactional public FeedSchedule patchSchedule(UUID farm,UUID id,String key,SchedulePatch r) {
        return guard.execute(farm,true,"PATCH","/feeding-schedules/"+id,key,r,FeedSchedule.class,()->{
            var old=repo.get(FEED_SCHEDULE,farm,id,FeedSchedule.class);UUID actor=guard.authorize(farm,true);
            available(old.status()!=ScheduleStatus.CANCELLED&&old.status()!=ScheduleStatus.COMPLETED,"Terminal schedule is immutable");
            valid(r.status()==null||r.status()==ScheduleStatus.CANCELLED,"Only cancellation is client-controlled");
            if(r.status()==ScheduleStatus.CANCELLED) {
                valid(r.barnId()==null&&r.productionBatchId()==null&&r.feedTypeId()==null&&r.plannedQuantity()==null&&r.scheduledTime()==null&&r.startDate()==null&&r.endDate()==null&&r.frequency()==null&&r.assignedMembershipId()==null&&r.durationMinutes()==null&&r.expectedTimePlanVersion()==null,"Cancellation cannot include schedule edits");
                repo.update(FEED_SCHEDULE,farm,id,values("status","CANCELLED","cancellation_effective_at",clock.now(),"updated_at",Timestamp.from(Instant.now())));work.cancelPending(farm,id,true,actor);
            } else {
                available(old.status()==ScheduleStatus.PLANNED&&old.startDate().atTime(old.scheduledTime()).isAfter(clock.now()),"Only future unused schedules can be edited");
                UUID barn=r.barnId()!=null?r.barnId():r.productionBatchId()!=null?null:old.barnId();
                UUID batch=r.productionBatchId()!=null?r.productionBatchId():r.barnId()!=null?null:old.productionBatchId();
                valid(!(r.barnId()!=null&&r.productionBatchId()!=null),"Exactly one scope");
                var merged=new ScheduleRequest(barn,batch,r.feedTypeId()==null?old.feedTypeId():r.feedTypeId(),r.plannedQuantity()==null?old.plannedQuantity():r.plannedQuantity(),
                        r.scheduledTime()==null?old.scheduledTime():r.scheduledTime(),r.startDate()==null?old.startDate():r.startDate(),r.endDate()==null?old.endDate():r.endDate(),
                        r.frequency()==null?old.frequency():r.frequency(),r.assignedMembershipId()==null?old.assignedMembershipId():r.assignedMembershipId(),
                        r.durationMinutes()==null?old.durationMinutes():r.durationMinutes());
                validateSchedule(farm,merged);valid(merged.startDate().atTime(merged.scheduledTime()).isAfter(clock.now()),"Edited schedule must remain future");
                boolean timeChanged=!Objects.equals(old.scheduledTime(),merged.scheduledTime())||!Objects.equals(old.startDate(),merged.startDate())
                        ||!Objects.equals(old.endDate(),merged.endDate())||old.frequency()!=merged.frequency()
                        ||!Objects.equals(old.assignedMembershipId(),merged.assignedMembershipId())||!Objects.equals(old.durationMinutes(),merged.durationMinutes());
                if(timeChanged)times.planSourceAssignment(farm,new SourceRef(SourceType.FEEDING,id),merged.assignedMembershipId(),
                        WorkTimeService.sourceRule(merged.startDate(),merged.endDate(),merged.scheduledTime(),merged.durationMinutes(),merged.frequency()==Frequency.DAILY),r.expectedTimePlanVersion());
                var v=scheduleValues(merged);v.put("updated_at",Timestamp.from(Instant.now()));repo.update(FEED_SCHEDULE,farm,id,v);
                if(!Objects.equals(old.assignedMembershipId(),merged.assignedMembershipId())) {
                    if(old.assignedMembershipId()!=null)scopeVersions.touch(farm,old.assignedMembershipId());
                    if(merged.assignedMembershipId()!=null)scopeVersions.touch(farm,merged.assignedMembershipId());
                }
                work.reconcileFeedingPatch(farm,id,merged,clock.now(),actor,timeChanged);
            }
            repo.audit(farm,actor,r.status()==null?"UPDATE":"CANCEL",FEED_SCHEDULE,id,null);
            var row=repo.get(FEED_SCHEDULE,farm,id,FeedSchedule.class);sync.feedingSchedule(actor,row);return row;
        });
    }
    @Transactional public FeedLog createLog(UUID farm,String key,LogRequest r) {
        return guard.execute(farm,false,"POST","/daily-feed-logs",key,r,FeedLog.class,()->{
            policy.scope(farm,r.barnId(),r.productionBatchId(),false);policy.actual(r.fedAt());var type=activeType(farm,r.feedTypeId());
            FeedSchedule schedule=null;
            if(r.scheduleId()!=null) {
                schedule=repo.get(FEED_SCHEDULE,farm,r.scheduleId(),FeedSchedule.class);
                validateScheduledLog(farm,schedule,r);
            } else valid(r.occurrenceAt()==null,"Direct record has no scheduled occurrence");
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insert(FEED_LOG,values("id",id,"farm_id",farm,"barn_id",r.barnId(),"production_batch_id",r.productionBatchId(),"feed_type_id",r.feedTypeId(),
                    "schedule_id",r.scheduleId(),"occurrence_at",r.occurrenceAt(),"fed_at",r.fedAt(),"quantity",r.actualQuantity(),"unit",type.unit(),
                    "unit_price",type.referencePrice(),"quantity_kg",type.kgPerUnit()==null?null:r.actualQuantity().multiply(type.kgPerUnit()),
                    "cost_amount",r.actualQuantity().multiply(type.referencePrice()),"note",r.note(),"status","ACTIVE","created_by",actor));
            repo.audit(farm,actor,"CREATE",FEED_LOG,id,null);
            if(schedule!=null) {
                repo.update(FEED_SCHEDULE,farm,schedule.id(),values("status",feeds.resultStatus(farm,schedule).name(),"updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"RESULT_RECORDED",FEED_SCHEDULE,schedule.id(),id.toString());
                sync.feedingSchedule(actor,repo.get(FEED_SCHEDULE,farm,schedule.id(),FeedSchedule.class));
                work.occurrence(farm,schedule.id(),true,r.occurrenceAt(),schedule.assignedMembershipId(),actor,"COMPLETED");
                LocalDate next=r.occurrenceAt().toLocalDate().plusDays(1);
                if(schedule.frequency()==Frequency.DAILY&&(schedule.endDate()==null||!next.isAfter(schedule.endDate())))
                    work.occurrence(farm,schedule.id(),true,next.atTime(schedule.scheduledTime()),schedule.assignedMembershipId(),actor,"PLANNED");
            }
            expenses.feed(farm,id,actor);
            confirmations.invalidate(farm,r.productionBatchId(),r.fedAt());
            var row=repo.get(FEED_LOG,farm,id,FeedLog.class);sync.feedLog(actor,row);return row;
        });
    }

    /** The Agent and actual writer resolve the same historical clock and employee. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void validateScheduledLog(UUID farm,LogRequest request) {
        guard.authorize(farm,false);
        validateScheduledLog(farm,repo.get(FEED_SCHEDULE,farm,request.scheduleId(),FeedSchedule.class),request);
    }

    private void validateScheduledLog(UUID farm,FeedSchedule schedule,LogRequest request) {
        valid(schedule.farmId().equals(farm) && schedule.id().equals(request.scheduleId()),"Schedule farm/identity mismatch");
        available(schedule.status()==ScheduleStatus.PLANNED||schedule.status()==ScheduleStatus.IN_PROGRESS,"Schedule is not active");
        valid(Objects.equals(schedule.barnId(),request.barnId())&&Objects.equals(schedule.productionBatchId(),request.productionBatchId())
                &&schedule.feedTypeId().equals(request.feedTypeId()),"Schedule scope/feed type mismatch");
        valid(request.occurrenceAt()!=null,"Explicit occurrenceAt required");
        var approval=times.approvedOccurrence(farm,new SourceRef(SourceType.FEEDING,schedule.id()),request.occurrenceAt().toLocalDate());
        UUID occurrenceMember=approval.isPresent()?approval.get().assignedMembershipId():schedule.assignedMembershipId();
        policy.executor(occurrenceMember);
        if(approval.isPresent())valid(approval.get().rule().occurrence(request.occurrenceAt().toLocalDate()).startsAt().equals(request.occurrenceAt()),"Occurrence outside approved schedule");
        else valid(request.occurrenceAt().toLocalTime().equals(schedule.scheduledTime())&&!request.occurrenceAt().toLocalDate().isBefore(schedule.startDate())
                &&(schedule.endDate()==null||!request.occurrenceAt().toLocalDate().isAfter(schedule.endDate())),"Occurrence outside schedule");
        policy.actual(request.occurrenceAt());valid(!request.fedAt().isBefore(request.occurrenceAt()),"Result cannot precede occurrence");
        policy.assignee(farm,occurrenceMember);
    }
    @Transactional public FeedLog voidLog(UUID farm,UUID id,String key,VoidRequest r) {
        return guard.execute(farm,true,"POST","/daily-feed-logs/"+id+"/void",key,r,FeedLog.class,()->{
            var log=repo.get(FEED_LOG,farm,id,FeedLog.class);available(log.status().equals("ACTIVE"),"Already voided");UUID actor=guard.authorize(farm,true);
            repo.update(FEED_LOG,farm,id,values("status","VOIDED","void_reason",r.reason().trim(),"voided_by",actor,"voided_at",Timestamp.from(Instant.now())));
            repo.audit(farm,actor,"VOID",FEED_LOG,id,r.reason().trim());
            if(log.scheduleId()!=null) {
                var s=repo.get(FEED_SCHEDULE,farm,log.scheduleId(),FeedSchedule.class);
                if(s.status()!=ScheduleStatus.CANCELLED) {
                    repo.update(FEED_SCHEDULE,farm,s.id(),values("status",feeds.resultStatus(farm,s).name(),"updated_at",Timestamp.from(Instant.now())));
                    sync.feedingSchedule(actor,repo.get(FEED_SCHEDULE,farm,s.id(),FeedSchedule.class));
                    work.occurrence(farm,s.id(),true,log.occurrenceAt(),s.assignedMembershipId(),actor,"PLANNED");
                } else work.occurrence(farm,s.id(),true,log.occurrenceAt(),s.assignedMembershipId(),actor,"CANCELLED");
                repo.audit(farm,actor,"RESULT_VOIDED",FEED_SCHEDULE,s.id(),id.toString());
            }
            expenses.feed(farm,id,actor);
            confirmations.invalidate(farm,log.productionBatchId(),log.fedAt());
            var row=repo.get(FEED_LOG,farm,id,FeedLog.class);sync.feedLog(actor,row);return row;
        });
    }
    @Transactional(readOnly=true) public PageResponse<FeedType> types(UUID farm,int page,int size) {
        return list(farm,page,size,FEED_TYPE,FeedType.class);
    }
    @Transactional(readOnly=true) public FeedType getType(UUID farm,UUID id) {
        return get(farm,id,FEED_TYPE,FeedType.class);
    }
    @Transactional(readOnly=true) public PageResponse<FeedSchedule> schedules(UUID farm,int page,int size) {
        return list(farm,page,size,FEED_SCHEDULE,FeedSchedule.class);
    }
    @Transactional(readOnly=true) public FeedSchedule getSchedule(UUID farm,UUID id) {
        return get(farm,id,FEED_SCHEDULE,FeedSchedule.class);
    }
    @Transactional(readOnly=true) public PageResponse<FeedLog> logs(UUID farm,int page,int size) {
        return list(farm,page,size,FEED_LOG,FeedLog.class);
    }
    @Transactional(readOnly=true) public FeedLog getLog(UUID farm,UUID id) {
        return get(farm,id,FEED_LOG,FeedLog.class);
    }
    @Transactional(readOnly=true) public <T> T get(UUID farm,UUID id,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);T result=repo.get(table,farm,id,type);
        if(table==FEED_SCHEDULE && tenant.getRole()!=FarmRole.FARM_OWNER
                && !tenant.getMembershipId().equals(((FeedSchedule)result).assignedMembershipId()))throw new OperationsNotFoundException();
        return result;
    }
    @Transactional(readOnly=true) public <T> PageResponse<T> list(UUID farm,int page,int size,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);
        UUID assignee=table==FEED_SCHEDULE && tenant.getRole()!=FarmRole.FARM_OWNER?tenant.getMembershipId():null;
        return repo.list(table,farm,page,size,assignee,type);
    }
}
