package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
import com.smartcattle.core_service.domain.operations.shared.*;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import java.time.*;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.math.BigDecimal;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationService;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockService;

@Service @RequiredArgsConstructor
public class FeedService {
    private final FarmCommandGuard guard;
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
    private final StockService stock;

    @Transactional public FeedType createType(UUID farm,String key,TypeRequest r) {
        return guard.execute(farm,true,"POST","/feed-types",key,r,FeedType.class,()->{
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            var conversion=r.kgPerUnit();
            if(r.unit().trim().equalsIgnoreCase("kg")) {
                valid(conversion==null||conversion.compareTo(BigDecimal.ONE)==0,"kgPerUnit for kg must be 1");
                conversion=BigDecimal.ONE;
            }
            repo.insertFeedType(farm,id,new FeedTypeWrite(r.name().trim(),r.unit().trim(),conversion,r.referencePrice(),r.status()==null?FeedStatus.ACTIVE:r.status()));
            repo.audit(farm,actor,"CREATE",FEED_TYPE,id,null);
            var row=repo.getFeedType(farm,id);sync.feedType(actor,row);return row;
        });
    }
    @Transactional public FeedType patchType(UUID farm,UUID id,String key,TypePatch r) {
        return guard.execute(farm,true,"PATCH","/feed-types/"+id,key,r,FeedType.class,()->{
            var old=repo.getFeedType(farm,id);
            String name=r.name()==null?old.name():r.name().trim(),unit=r.unit()==null?old.unit():r.unit().trim();
            valid(!name.isBlank()&&!unit.isBlank(),"Name and unit must not be blank");
            boolean unitChanged=!unit.equals(old.unit());
            var conversion=r.kgPerUnit()==null?old.kgPerUnit():r.kgPerUnit();
            if(unitChanged) {
                available(!feeds.typeReferenced(farm,id) && !stock.isTracked(farm,StockItemKind.FEED,id),
                        "Unit cannot change after a schedule, log, or stock tracking references the feed type");
                valid(r.referencePrice()!=null,"Changing unit requires an explicit new referencePrice");
                // A missing conversion for a new unit means unknown, never the prior unit's factor.
                conversion=r.kgPerUnit();
            }
            if(unit.equalsIgnoreCase("kg")) {
                valid(conversion==null||conversion.compareTo(BigDecimal.ONE)==0,"kgPerUnit for kg must be 1");
                conversion=BigDecimal.ONE;
            }
            // A new unit has a new price by definition; within the same unit a > 3× move is most likely a typo.
            if(!unitChanged && !Boolean.TRUE.equals(r.confirmPriceJump()) && PriceJump.beyond(old.referencePrice(),r.referencePrice()))
                throw PriceJump.unconfirmed(old.referencePrice(),r.referencePrice(),"previous price");
            repo.updateFeedType(farm,id,new FeedTypeWrite(name,unit,conversion,r.referencePrice()==null?old.referencePrice():r.referencePrice(),r.status()==null?old.status():r.status()));
            UUID actor=guard.authorize(farm,true);repo.audit(farm,actor,"UPDATE",FEED_TYPE,id,null);
            var row=repo.getFeedType(farm,id);sync.feedType(actor,row);return row;
        });
    }

    /**
     * Owner-only audited batch price correction for active feed logs of a feed type in [from, to).
     * Voids each affected log and creates an immutable replacement preserving work_task_id, fed_by, and quantity
     * (physical stock does not change).
     */
    @Transactional public RepriceLogsResponse repriceLogs(UUID farm,UUID feedTypeId,String key,RepriceLogsRequest r) {
        return guard.execute(farm,true,"POST","/feed-types/"+feedTypeId+"/reprice-logs",key,r,RepriceLogsResponse.class,()->{
            UUID actor=guard.authorize(farm,true);
            var type=repo.getFeedType(farm,feedTypeId);
            valid(r.from()!=null && r.to()!=null && r.from().isBefore(r.to())
                    && Duration.between(r.from(),r.to()).compareTo(Duration.ofDays(366))<=0,
                    "Reprice period must be [from, to) and at most 366 days");
            String reason=r.reason().strip();
            valid(reason.length()>=5,"Reason must say why the price is corrected (at least 5 characters)");
            // The catalog price is what the next feeding is booked at: correcting old logs alone repeats the typo.
            if(!Boolean.FALSE.equals(r.updateReferencePrice())
                    && (type.referencePrice()==null || type.referencePrice().compareTo(r.unitPrice())!=0)) {
                repo.updateFeedType(farm,feedTypeId,new FeedTypeWrite(type.name(),type.unit(),type.kgPerUnit(),r.unitPrice(),type.status()));
                repo.audit(farm,actor,"UPDATE",FEED_TYPE,feedTypeId,"Reference price "+type.referencePrice()+" -> "+r.unitPrice()+": "+reason);
                sync.feedType(actor,repo.getFeedType(farm,feedTypeId));
            }
            var candidates=feeds.activeLogsForReprice(farm,feedTypeId,r.from(),r.to(),r.productionBatchId());
            int replaced=0;
            BigDecimal oldTotal=BigDecimal.ZERO;
            BigDecimal newTotal=BigDecimal.ZERO;
            Map<UUID,LocalDateTime> invalidatedBatches=new LinkedHashMap<>();
            for(var c:candidates) {
                if(c.unitPrice()!=null && c.unitPrice().compareTo(r.unitPrice())==0)continue;
                UUID newId=UUID.randomUUID();
                repo.voidFeedLog(farm,c.id(),actor,reason);
                feeds.insertPriceReplacement(farm,c.id(),newId,actor,r.unitPrice(),reason);
                repo.audit(farm,actor,"REPRICE",FEED_LOG,newId,"Repriced "+c.id()+" from "+c.unitPrice()+" to "+r.unitPrice()+": "+reason);
                expenses.feed(farm,c.id(),actor);
                expenses.feed(farm,newId,actor);
                sync.feedLog(actor,repo.getFeedLog(farm,c.id()));
                sync.feedLog(actor,repo.getFeedLog(farm,newId));
                if(c.productionBatchId()!=null) {
                    invalidatedBatches.merge(c.productionBatchId(),c.fedAt(),(a,b)->a.isBefore(b)?a:b);
                }
                replaced++;
                oldTotal=oldTotal.add(c.costAmount()==null?BigDecimal.ZERO:c.costAmount());
                newTotal=newTotal.add(c.quantity().multiply(r.unitPrice()).setScale(2,java.math.RoundingMode.HALF_UP));
            }
            for(var entry:invalidatedBatches.entrySet()) {
                confirmations.invalidate(farm,entry.getKey(),entry.getValue());
            }
            return new RepriceLogsResponse(replaced,oldTotal,newTotal);
        });
    }
    private FeedType activeType(UUID farm,UUID id) {var f=repo.getFeedType(farm,id);available(f.status()==FeedStatus.ACTIVE,"Feed type inactive");return f;}
    private void validateSchedule(UUID farm,ScheduleRequest r) {
        policy.scope(farm,r.barnId(),r.productionBatchId(),false);activeType(farm,r.feedTypeId());policy.assignee(farm,r.assignedMembershipId());
        valid(r.endDate()==null||!r.endDate().isBefore(r.startDate()),"Invalid date range");
        valid(r.frequency()!=Frequency.ONCE||r.startDate().equals(r.endDate()),"ONCE requires equal start/end date");
    }
    private FeedScheduleWrite scheduleWrite(ScheduleRequest r) {
        return new FeedScheduleWrite(r.barnId(),r.productionBatchId(),r.feedTypeId(),r.plannedQuantity(),
                r.scheduledTime(),r.startDate(),r.endDate(),r.frequency(),r.assignedMembershipId());
    }
    @Transactional public FeedSchedule createSchedule(UUID farm,String key,ScheduleRequest r) {
        return guard.execute(farm,true,"POST","/feeding-schedules",key,r,FeedSchedule.class,()->{
            validateSchedule(farm,r);UUID id=UUID.randomUUID(),actor=guard.authorize(farm,true);
            repo.insertFeedSchedule(farm,id,actor,scheduleWrite(r));
            times.planSourceAssignment(farm,new SourceRef(SourceType.FEEDING,id),r.assignedMembershipId(),
                    WorkTimeService.sourceRule(r.startDate(),r.endDate(),r.scheduledTime(),r.durationMinutes(),r.frequency()==Frequency.DAILY),0L);
            if(r.assignedMembershipId()!=null)scopeVersions.touch(farm,r.assignedMembershipId());
            repo.audit(farm,actor,"CREATE",FEED_SCHEDULE,id,null);
            work.occurrence(farm,id,true,r.startDate().atTime(r.scheduledTime()),r.assignedMembershipId(),actor,"PLANNED",true);
            var row=repo.getFeedSchedule(farm,id);sync.feedingSchedule(actor,row);return row;
        });
    }
    @Transactional public FeedSchedule patchSchedule(UUID farm,UUID id,String key,SchedulePatch r) {
        return guard.execute(farm,true,"PATCH","/feeding-schedules/"+id,key,r,FeedSchedule.class,()->{
            var old=repo.getFeedSchedule(farm,id);UUID actor=guard.authorize(farm,true);
            available(old.status()!=ScheduleStatus.CANCELLED&&old.status()!=ScheduleStatus.COMPLETED,"Terminal schedule is immutable");
            valid(r.status()==null||r.status()==ScheduleStatus.CANCELLED,"Only cancellation is client-controlled");
            if(r.status()==ScheduleStatus.CANCELLED) {
                valid(r.barnId()==null&&r.productionBatchId()==null&&r.feedTypeId()==null&&r.plannedQuantity()==null&&r.scheduledTime()==null&&r.startDate()==null&&r.endDate()==null&&r.frequency()==null&&r.assignedMembershipId()==null&&r.durationMinutes()==null&&r.expectedTimePlanVersion()==null,"Cancellation cannot include schedule edits");
                repo.cancelFeedSchedule(farm,id,clock.now());work.cancelPending(farm,id,true,actor);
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
                repo.updateFeedSchedule(farm,id,scheduleWrite(merged));
                if(!Objects.equals(old.assignedMembershipId(),merged.assignedMembershipId())) {
                    if(old.assignedMembershipId()!=null)scopeVersions.touch(farm,old.assignedMembershipId());
                    if(merged.assignedMembershipId()!=null)scopeVersions.touch(farm,merged.assignedMembershipId());
                }
                work.reconcileFeedingPatch(farm,id,merged,clock.now(),actor,timeChanged);
            }
            repo.audit(farm,actor,r.status()==null?"UPDATE":"CANCEL",FEED_SCHEDULE,id,null);
            var row=repo.getFeedSchedule(farm,id);sync.feedingSchedule(actor,row);return row;
        });
    }
    @Transactional public FeedLog createLog(UUID farm,String key,LogRequest r) {
        return createLogWithProvenance(farm,key,r,null,null);
    }

    /** Creates a feed log produced by an accepted feed work task, recording task link and actual feeder. */
    @Transactional public FeedLog createTaskLog(UUID farm,String key,LogRequest r,UUID workTaskId,UUID fedBy) {
        return createLogWithProvenance(farm,key,r,workTaskId,fedBy);
    }

    private FeedLog createLogWithProvenance(UUID farm,String key,LogRequest r,UUID workTaskId,UUID fedBy) {
        return guard.execute(farm,false,"POST","/daily-feed-logs",key,r,FeedLog.class,()->{
            policy.scope(farm,r.barnId(),r.productionBatchId(),false);policy.actual(r.fedAt());var type=activeType(farm,r.feedTypeId());
            FeedSchedule schedule=null;
            if(r.scheduleId()!=null) {
                schedule=repo.getFeedSchedule(farm,r.scheduleId());
                validateScheduledLog(farm,schedule,r);
            } else valid(r.occurrenceAt()==null,"Direct record has no scheduled occurrence");
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            UUID actualFeeder=fedBy!=null?fedBy:actor;
            repo.insertFeedLog(farm,id,actor,new FeedLogWrite(r.barnId(),r.productionBatchId(),r.feedTypeId(),r.scheduleId(),r.occurrenceAt(),r.fedAt(),r.actualQuantity(),type.unit(),type.referencePrice(),type.kgPerUnit()==null?null:r.actualQuantity().multiply(type.kgPerUnit()),r.actualQuantity().multiply(type.referencePrice()),r.note(),workTaskId,actualFeeder));
            stock.recordFeedIssue(farm,r.feedTypeId(),r.actualQuantity(),id,actor);
            repo.audit(farm,actor,"CREATE",FEED_LOG,id,null);
            if(schedule!=null) {
                repo.updateFeedScheduleStatus(farm,schedule.id(),feeds.resultStatus(farm,schedule));
                repo.audit(farm,actor,"RESULT_RECORDED",FEED_SCHEDULE,schedule.id(),id.toString());
                sync.feedingSchedule(actor,repo.getFeedSchedule(farm,schedule.id()));
                work.occurrence(farm,schedule.id(),true,r.occurrenceAt(),schedule.assignedMembershipId(),actor,"COMPLETED");
                LocalDate next=r.occurrenceAt().toLocalDate().plusDays(1);
                if(schedule.frequency()==Frequency.DAILY&&(schedule.endDate()==null||!next.isAfter(schedule.endDate())))
                    work.occurrence(farm,schedule.id(),true,next.atTime(schedule.scheduledTime()),schedule.assignedMembershipId(),actor,"PLANNED");
            }
            expenses.feed(farm,id,actor);
            confirmations.invalidate(farm,r.productionBatchId(),r.fedAt());
            var row=repo.getFeedLog(farm,id);sync.feedLog(actor,row);return row;
        });
    }

    /** The Agent and actual writer resolve the same historical clock and employee. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void validateScheduledLog(UUID farm,LogRequest request) {
        guard.authorize(farm,false);
        validateScheduledLog(farm,repo.getFeedSchedule(farm,request.scheduleId()),request);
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
            var log=repo.getFeedLog(farm,id);available(log.status().equals("ACTIVE"),"Already voided");UUID actor=guard.authorize(farm,true);
            repo.voidFeedLog(farm,id,actor,r.reason().trim());
            repo.audit(farm,actor,"VOID",FEED_LOG,id,r.reason().trim());
            if(log.scheduleId()!=null) {
                var s=repo.getFeedSchedule(farm,log.scheduleId());
                if(s.status()!=ScheduleStatus.CANCELLED) {
                    repo.updateFeedScheduleStatus(farm,s.id(),feeds.resultStatus(farm,s));
                    sync.feedingSchedule(actor,repo.getFeedSchedule(farm,s.id()));
                    work.occurrence(farm,s.id(),true,log.occurrenceAt(),s.assignedMembershipId(),actor,"PLANNED");
                } else work.occurrence(farm,s.id(),true,log.occurrenceAt(),s.assignedMembershipId(),actor,"CANCELLED");
                repo.audit(farm,actor,"RESULT_VOIDED",FEED_SCHEDULE,s.id(),id.toString());
            }
            expenses.feed(farm,id,actor);
            confirmations.invalidate(farm,log.productionBatchId(),log.fedAt());
            var row=repo.getFeedLog(farm,id);sync.feedLog(actor,row);return row;
        });
    }
    /** Owner-only historical correction. The cancelled source and all work chronology stay untouched. */
    @Transactional public FeedLog replaceLog(UUID farm,UUID predecessor,String key,ReplaceRequest r) {
        return guard.execute(farm,true,"POST","/daily-feed-logs/"+predecessor+"/replace",key,r,FeedLog.class,()->{
            UUID actor=guard.authorize(farm,true);
            var old=repo.getFeedLog(farm,predecessor);
            valid(r!=null&&r.actualQuantity()!=null&&r.actualQuantity().signum()>0,"Positive actualQuantity is required");
            valid(r.reason()!=null&&!r.reason().isBlank()&&r.reason().length()<=1000,"reason (1..1000) is required");
            available(old.status().equals("VOIDED")&&old.scheduleId()!=null&&old.occurrenceAt()!=null,
                    "Only a voided scheduled actual can be replaced");
            policy.actual(r.fedAt());
            valid(!r.fedAt().isBefore(old.occurrenceAt()),"Result cannot precede occurrence");
            UUID id=UUID.randomUUID();
            feeds.insertReplacement(farm,predecessor,id,actor,r);
            stock.recordFeedReplacement(farm,old.feedTypeId(),r.actualQuantity(),predecessor,id,actor);
            repo.audit(farm,actor,"REPLACE",FEED_LOG,id,"Replaces "+predecessor+": "+r.reason().strip());
            expenses.feed(farm,id,actor);
            confirmations.invalidate(farm,old.productionBatchId(),old.fedAt());
            if(!old.fedAt().equals(r.fedAt()))confirmations.invalidate(farm,old.productionBatchId(),r.fedAt());
            var row=repo.getFeedLog(farm,id);sync.feedLog(actor,row);return row;
        });
    }

    @Transactional(readOnly = true)
    public PageResponse<FeedTypeOption> activeTypes(UUID farm, String search) {
        guard.authorize(farm, false);
        return repo.activeFeedTypeOptions(farm, search == null ? "" : search.strip(), 10);
    }

    @Transactional(readOnly=true) public PageResponse<FeedType> types(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listFeedTypes(farm,page,size);
    }
    @Transactional(readOnly=true) public FeedType getType(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getFeedType(farm,id);
    }
    @Transactional(readOnly=true) public PageResponse<FeedSchedule> schedules(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listFeedSchedules(farm,page,size,tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId());
    }
    @Transactional(readOnly=true) public FeedSchedule getSchedule(UUID farm,UUID id) {
        guard.authorize(farm,false);var row=repo.getFeedSchedule(farm,id);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!tenant.getMembershipId().equals(row.assignedMembershipId()))throw new OperationsNotFoundException();
        return row;
    }
    @Transactional(readOnly=true) public PageResponse<FeedLog> logs(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listFeedLogs(farm,page,size);
    }
    @Transactional(readOnly=true) public FeedLog getLog(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getFeedLog(farm,id);
    }
}
