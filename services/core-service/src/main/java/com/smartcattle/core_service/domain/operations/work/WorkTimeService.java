package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import java.util.Objects;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundView;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.ExecutionRound;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingResult;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Status;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException.Reason;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;

/** One farm-serialized policy, shared by planned source writers; never called to reject actual facts. */
@Service
@RequiredArgsConstructor
public class WorkTimeService {
    private final WorkTimeRepository times;
    private final FarmCommandGuard guard;
    private final OperationsPolicy policy;
    private final OperationsRepository operations;
    private final WorkTaskRepository tasks;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopeVersions;
    private final WorkNotifications notifications;

    public SourceRef sourceOf(WorkTask task) {
        UUID id=switch(task.sourceType()) {case STANDALONE->task.id();case FEEDING->task.feedingScheduleId();case CARE->task.careScheduleId();case VACCINATION->task.vaccinationScheduleId();};
        return new SourceRef(task.sourceType(),id);
    }
    public Optional<Plan> approvedOccurrence(UUID farm,SourceRef source,LocalDate date) {
        return times.planForOccurrence(farm,source,date);
    }

    /** Actual writers merge these facts into their single optimistic task mutation. */
    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTaskPatch timingChanges(WorkTask task,String state,UUID member,LocalDateTime at,boolean explicitReplan) {
        return timingChanges(task,state,member,at,explicitReplan,false);
    }
    private WorkTaskPatch timingChanges(WorkTask task,String state,UUID member,LocalDateTime at,boolean explicitReplan,boolean initial) {
        boolean terminal=state.equals("COMPLETED")||state.equals("CANCELLED");
        boolean wasTerminal=task.status().equals("COMPLETED")||task.status().equals("CANCELLED");
        if(wasTerminal && terminal && !initial)return new WorkTaskPatch(); // Immutable terminal snapshots.
        if(!terminal && !explicitReplan && !initial && (wasTerminal || task.timingState()==TimingState.REPLAN_REQUIRED)) {
            if(task.plannedStartsAt()==null)return new WorkTaskPatch();
            return new WorkTaskPatch().timingState(TimingState.REPLAN_REQUIRED);
        }
        if(terminal && task.timeSlotId()!=null) {
            if(task.executionRoundId()==null || roundCompleted(task.farmId(),task.executionRoundId(),task.scheduledAt().toLocalDate())) {
                times.releaseSlot(task.farmId(),task.timeSlotId());
                return new WorkTaskPatch().timingState(TimingState.RELEASED);
            }
            return new WorkTaskPatch(); // Another child still owns the shared round reservation.
        }
        if(state.equals("CANCELLED"))return new WorkTaskPatch(); // Do not invent a cancelled task's missing past slot.
        var maybe=times.planForOccurrence(task.farmId(),sourceOf(task),at.toLocalDate());
        if(maybe.isEmpty() || maybe.get().assignedMembershipId()==null)return new WorkTaskPatch();
        Plan plan=maybe.get();Window window=plan.standaloneWindow()!=null?plan.standaloneWindow():plan.rule().occurrence(at.toLocalDate());
        if(!Objects.equals(plan.assignedMembershipId(),member) || (task.sourceType()!=SourceType.VACCINATION && !window.startsAt().equals(at)))
            return snapshot(plan,window,null,TimingState.REPLAN_REQUIRED);
        boolean completed=state.equals("COMPLETED") && (plan.executionRoundId()==null || roundCompleted(task.farmId(),plan.executionRoundId(),at.toLocalDate()));
        var attempt=times.acquireOccurrence(plan,window,completed,explicitReplan);
        if(attempt.reason()!=null) {
            if(explicitReplan)throw new WorkTimeConflictException(attempt.reason(),member,window,List.of(plan.source()));
            return snapshot(plan,window,attempt.slot()==null?null:attempt.slot().id(),TimingState.REPLAN_REQUIRED);
        }
        return snapshot(plan,window,attempt.slot().id(),completed?TimingState.RELEASED:TimingState.RESERVED);
    }

    private WorkTaskPatch snapshot(Plan plan,Window window,UUID slot,TimingState state) {
        return new WorkTaskPatch().timeSlotId(slot).timingState(state).plannedStartsAt(window.startsAt()).plannedEndsAt(window.endsAt())
                .timePlanVersion(plan.version()).executionRoundId(plan.executionRoundId());
    }

    private boolean roundCompleted(UUID farm,UUID round,LocalDate date) {
        var children=times.plansForRoundOccurrence(farm,round,date);
        if(children.isEmpty())return false;
        for(var child:children) {
            boolean done=Boolean.TRUE.equals(times.feedingOccurrenceCompleted(farm,child.source().id(),child.rule().occurrence(date).startsAt()));
            if(!done)return false;
        }
        return true;
    }

    /** New task creation owns the initial version; capture facts before its CREATE audit/sync. */
    @Transactional(propagation=Propagation.MANDATORY)
    public TimingResult initializeOccurrence(UUID farm,UUID id,UUID actor) {
        return initializeOccurrence(farm,id,actor,false);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public TimingResult initializeOccurrence(UUID farm,UUID id,UUID actor,boolean explicitReplan) {
        var task=tasks.get(farm,id);var changes=timingChanges(task,task.status(),task.assignedMembershipId(),task.scheduledAt(),explicitReplan,true);
        if(!changes.isEmpty())operations.initializeWorkTiming(farm,id,
                changes.timeSlotIdOr(task.timeSlotId()),
                changes.timingStateOr(task.timingState()),
                changes.plannedStartsAtOr(task.plannedStartsAt()),
                changes.plannedEndsAtOr(task.plannedEndsAt()),
                changes.timePlanVersionOr(task.timePlanVersion()),
                changes.executionRoundIdOr(task.executionRoundId()));
        var updated=tasks.get(farm,id);notifyTiming(updated);
        return result(updated);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public TimingResult reconcileOccurrence(UUID farm,UUID id,UUID actor) {
        return reconcileOccurrence(farm,id,actor,false);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public TimingResult reconcileOccurrence(UUID farm,UUID id,UUID actor,boolean explicitReplan) {
        var before=tasks.get(farm,id);var changes=timingChanges(before,before.status(),before.assignedMembershipId(),before.scheduledAt(),explicitReplan);
        if(!changes.isEmpty() && timingDiffers(before,changes)) {
            var updated=tasks.update(farm,before,changes);
            operations.audit(farm,actor,"TIME_RECONCILE",WORK_TASK,id,"Captured occurrence reservation state");
            sync.workTask(actor,updated);notifyTiming(updated);return result(updated);
        }
        notifyTiming(before);return result(before);
    }
    private boolean timingDiffers(WorkTask task,WorkTaskPatch changes) {
        return changes.differsFrom(task);
    }
    public void notifyTiming(WorkTask task) {
        if(task.timingState()==TimingState.REPLAN_REQUIRED && !task.status().equals("COMPLETED") && !task.status().equals("CANCELLED"))notifications.replanRequired(task.farmId(),task.id());
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void publishReleasedSiblings(WorkTask task,UUID actor) {
        if(task.timeSlotId()==null || task.executionRoundId()==null)return;
        boolean released=Boolean.TRUE.equals(times.slotReleased(task.farmId(),task.timeSlotId()));
        if(!released)return;
        publishReleasedSlotSnapshots(task.farmId(),task.timeSlotId(),actor);
    }

    /** Source cancellation must also finish a shared occurrence whose last child has no task yet. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void releaseCancelledFeedingOccurrences(UUID farm,UUID source,UUID actor) {
        var slots=times.sharedFeedingSlots(farm,source);
        valid(slots.size()<=10000,"Source cancellation exceeds 10000 shared reservations");
        for(var slot:slots) {
            if(roundCompleted(farm,slot.roundId(),slot.occurrenceAt().toLocalDate())) {
                times.releaseSlot(farm,slot.id());
                publishReleasedSlotSnapshots(farm,slot.id(),actor);
            }
        }
    }

    private void publishReleasedSlotSnapshots(UUID farm,UUID slot,UUID actor) {
        var ids=times.terminalTaskIdsForSlot(farm,slot);
        for(UUID id:ids) {
            var old=tasks.get(farm,id);var updated=tasks.update(farm,old,new WorkTaskPatch().timingState(TimingState.RELEASED));
            operations.audit(farm,actor,"TIME_RELEASE",WORK_TASK,id,"All shared round children completed or cancelled");sync.workTask(actor,updated);
        }
    }
    private TimingResult result(WorkTask task) {
        String reason=task.timingState()==TimingState.UNSCHEDULED?"UNKNOWN_TIME_WINDOW":task.timingState()==TimingState.REPLAN_REQUIRED?"REPLAN_REQUIRED":null;
        return new TimingResult(task.timingState(),task.timeSlotId(),reason);
    }

    /** An explicit group/split replans only untouched occurrences at/after its effective date. */
    private void reconcilePlannedSources(List<Plan> plans,LocalDate from,UUID actor) {
        for(var plan:plans) {
            var ids=times.plannedFeedingTaskIdsFrom(plan.farmId(),plan.source().id(),from);
            valid(ids.size()<=10000,"Round replan exceeds 10000 existing tasks");
            Set<LocalDate> dates=new TreeSet<>();dates.add(from);
            for(UUID id:ids) {
                var old=tasks.get(plan.farmId(),id);LocalDate date=old.scheduledAt().toLocalDate();dates.add(date);
                var desired=plan.rule().occurrence(date).startsAt();
                if(!old.scheduledAt().equals(desired)) {
                    var changes=new WorkTaskPatch().status("CANCELLED").merge(timingChanges(old,"CANCELLED",old.assignedMembershipId(),old.scheduledAt(),false));
                    var updated=tasks.update(plan.farmId(),old,changes);operations.audit(plan.farmId(),actor,"ROUND_REPLAN",WORK_TASK,id,"Replaced untouched occurrence identity");sync.workTask(actor,updated);
                }else {
                    var changes=new WorkTaskPatch().assignedMembershipId(plan.assignedMembershipId()).merge(timingChanges(old,"PLANNED",plan.assignedMembershipId(),desired,true));
                    boolean memberChanged=!Objects.equals(old.assignedMembershipId(),plan.assignedMembershipId());
                    if(memberChanged || timingDiffers(old,changes)) {
                        var updated=tasks.update(plan.farmId(),old,changes);operations.audit(plan.farmId(),actor,"ROUND_REPLAN",WORK_TASK,id,"Explicit round placement");
                        if(memberChanged)notifications.assigned(plan.farmId(),id);sync.workTask(actor,updated);
                    }
                }
            }
            for(var date:dates) {
                var at=plan.rule().occurrence(date).startsAt();
                var existingStates=times.feedingTaskStates(plan.farmId(),plan.source().id(),at);
                if(!existingStates.isEmpty()) {
                    available(existingStates.stream().allMatch("PLANNED"::equals),"A historical occurrence identity cannot be reused; choose another explicit clock");
                    continue;
                }
                UUID id=UUID.randomUUID();operations.insertSourceTask(plan.farmId(),id,actor,plan.source(),at,plan.assignedMembershipId(),Status.PLANNED,null);
                initializeOccurrence(plan.farmId(),id,actor,true);operations.audit(plan.farmId(),actor,"CREATE",WORK_TASK,id,"Explicit round occurrence");notifications.assigned(plan.farmId(),id);sync.workTask(actor,tasks.get(plan.farmId(),id));
            }
        }
    }

    @Transactional
    public RoundView createRound(UUID farm,String key,RoundRequest request) {
        return guard.execute(farm,true,"POST","/work-tasks/execution-rounds",key,request,RoundView.class,()->{
            valid(request.feedingScheduleIds()!=null && request.feedingScheduleIds().size()>=2 && request.feedingScheduleIds().size()<=20,"A feeding round requires 2..20 sources");
            Set<UUID> ids=new HashSet<>(request.feedingScheduleIds());
            valid(!ids.contains(null) && ids.size()==request.feedingScheduleIds().size() && request.expectedPlanVersions()!=null && ids.equals(request.expectedPlanVersions().keySet()),"Each distinct source needs its expected plan version");
            valid(request.effectiveFrom()!=null && request.assignedMembershipId()!=null,"Explicit effectiveFrom and assignee are required");
            policy.assignee(farm,request.assignedMembershipId());
            var oldPlans=new ArrayList<Plan>();Rule common=null;
            for(UUID id:request.feedingScheduleIds()) {
                var source=new SourceRef(SourceType.FEEDING,id);var schedule=operations.getFeedSchedule(farm,id);
                unexecutedFrom(farm,schedule,request.effectiveFrom());
                var plan=times.planForSource(farm,source).orElseThrow(()->new WorkTimeConflictException(Reason.UNVERIFIED,request.assignedMembershipId(),null,List.of(source)));
                if(plan.rule()==null)throw new WorkTimeConflictException(Reason.UNVERIFIED,request.assignedMembershipId(),null,List.of(source));
                available(Objects.equals(request.expectedPlanVersions().get(id),plan.version()) && plan.executionRoundId()==null,"Source plan version or round conflict");
                available(plan.assignedMembershipId()==null || plan.assignedMembershipId().equals(request.assignedMembershipId()),"Reassign different employees explicitly before grouping");
                available(!request.effectiveFrom().isBefore(plan.effectiveFrom()) && plan.rule().includes(request.effectiveFrom()),"Invalid round effective date");
                if(common==null)common=plan.rule();else valid(common.equals(plan.rule()),"Feeding round sources require identical time rules");
                oldPlans.add(plan);
            }
            var round=times.createRound(new ExecutionRound(UUID.randomUUID(),farm,request.assignedMembershipId(),common,request.effectiveFrom(),0));
            var planned=new ArrayList<Plan>();
            for(var old:oldPlans) {
                releasePlanFrom(old,request.effectiveFrom());
                planned.add(times.savePlan(new Plan(old.id(),farm,old.source(),request.assignedMembershipId(),old.rule(),request.effectiveFrom(),old.version(),round.id()),old.version(),true));
            }
            // Validate the final grouped graph, never a transient half-grouped state.
            planned.forEach(this::assertAssignmentAvailable);
            UUID actor=guard.authorize(farm,true);
            for(var plan:planned)publishFeedingPlacement(farm,plan,actor,false);
            reconcilePlannedSources(planned,request.effectiveFrom(),actor);
            return new RoundView(round,List.copyOf(planned));
        });
    }

    @Transactional(readOnly=true)
    public RoundView getRound(UUID farm,UUID id) {
        guard.authorize(farm,true);
        return new RoundView(times.round(farm,id),List.copyOf(times.plansForRound(farm,id)));
    }

    @Transactional
    public RoundView splitRound(UUID farm,UUID id,String key,SplitRequest request) {
        return guard.execute(farm,true,"POST","/work-tasks/execution-rounds/"+id+"/split",key,request,RoundView.class,()->{
            var round=times.round(farm,id);var oldPlans=times.plansForRound(farm,id);
            valid(request.expectedVersion()!=null && request.expectedVersion()>=0 && request.effectiveFrom()!=null && request.placements()!=null,"Explicit round version, effective date and placements are required");
            available(round.version()==request.expectedVersion() && oldPlans.size()>=2 && oldPlans.size()<=20,"Execution round version or membership conflict");
            available(!request.effectiveFrom().isBefore(round.effectiveFrom()) && round.rule().includes(request.effectiveFrom()),"Invalid split effective date");
            Set<UUID> ids=new HashSet<>();request.placements().forEach(p->{valid(p!=null && p.feedingScheduleId()!=null && ids.add(p.feedingScheduleId()),"Each split source must occur exactly once");});
            valid(request.placements().size()==oldPlans.size() && ids.equals(new HashSet<>(oldPlans.stream().map(p->p.source().id()).toList())),"Split must include every round source");
            var candidates=new ArrayList<Plan>();
            Set<UUID> cancelledSources=new HashSet<>();
            for(var old:oldPlans) {
                var placement=request.placements().stream().filter(p->p.feedingScheduleId().equals(old.source().id())).findFirst().orElseThrow();
                valid(placement.assignedMembershipId()!=null && placement.expectedPlanVersion()!=null,"Each split placement requires an assignee and version");
                available(Objects.equals(placement.expectedPlanVersion(),old.version()) && !request.effectiveFrom().isBefore(old.effectiveFrom()),"Source time plan version conflict");
                var schedule=operations.getFeedSchedule(farm,old.source().id());
                if(schedule.status().name().equals("CANCELLED")) {
                    // Detach, never resurrect or alter a cancelled source. Its version still participates.
                    available(Objects.equals(placement.assignedMembershipId(),old.assignedMembershipId())
                            && Objects.equals(placement.scheduledTime(),old.rule().startTime())
                            && Objects.equals(placement.durationMinutes(),old.rule().durationMinutes()),"Cancelled split placement must retain its original assignee and timing");
                    unexecutedOccurrencesFrom(farm,schedule,request.effectiveFrom());
                    cancelledSources.add(old.source().id());
                    candidates.add(new Plan(old.id(),farm,old.source(),old.assignedMembershipId(),old.rule(),request.effectiveFrom(),old.version(),null));
                    continue;
                }
                policy.assignee(farm,placement.assignedMembershipId());
                unexecutedFrom(farm,schedule,request.effectiveFrom());
                Rule rule=sourceRule(old.rule().firstDate(),old.rule().lastDate(),placement.scheduledTime(),placement.durationMinutes(),old.rule().daily());
                candidates.add(new Plan(old.id(),farm,old.source(),placement.assignedMembershipId(),rule,request.effectiveFrom(),old.version(),null));
            }
            var releasedSlots=times.releaseRoundSlotsFrom(farm,id,request.effectiveFrom());
            var planned=new ArrayList<Plan>();
            for(var candidate:candidates)planned.add(times.savePlan(candidate,candidate.version(),true));
            // Every placement participates; a partial split is never committed.
            var activePlans=planned.stream().filter(plan->!cancelledSources.contains(plan.source().id())).toList();
            activePlans.forEach(this::assertAssignmentAvailable);
            var updated=times.bumpRoundVersion(farm,id,request.expectedVersion());
            UUID actor=guard.authorize(farm,true);
            for(var plan:planned)publishFeedingPlacement(farm,plan,actor,true);
            releasedSlots.forEach(slot->publishReleasedSlotSnapshots(farm,slot,actor));
            reconcilePlannedSources(activePlans,request.effectiveFrom(),actor);
            return new RoundView(updated,List.copyOf(planned));
        });
    }

    private void unexecutedFrom(UUID farm,FeedSchedule schedule,LocalDate from) {
        available(!schedule.status().name().equals("CANCELLED") && (schedule.frequency()==Frequency.DAILY || !schedule.status().name().equals("COMPLETED")),"Terminal feeding schedule cannot be grouped");
        unexecutedOccurrencesFrom(farm,schedule,from);
    }

    private void unexecutedOccurrencesFrom(UUID farm,FeedSchedule schedule,LocalDate from) {
        available(!Boolean.TRUE.equals(times.performedFeedingOccurrencesFrom(farm,schedule.id(),from)),"Performed source occurrences cannot be grouped or split");
    }

    private void releasePlanFrom(Plan old,LocalDate from) {
        times.releasePlanSlotsFrom(old.farmId(),old.id(),from);
    }

    private void publishFeedingPlacement(UUID farm,Plan plan,UUID actor,boolean split) {
        var before=operations.getFeedSchedule(farm,plan.source().id());
        operations.updateFeedingAssignment(farm,plan.source().id(),plan.assignedMembershipId(),split?plan.rule().startTime():null);
        if(!Objects.equals(before.assignedMembershipId(),plan.assignedMembershipId())) {
            if(before.assignedMembershipId()!=null)scopeVersions.touch(farm,before.assignedMembershipId());
            scopeVersions.touch(farm,plan.assignedMembershipId());
        }
        operations.audit(farm,actor,split?"ROUND_SPLIT":"ROUND_GROUP",Table.FEED_SCHEDULE,plan.source().id(),"Time plan version "+plan.version());
        sync.feedingSchedule(actor,operations.getFeedSchedule(farm,plan.source().id()));
    }

    @Transactional
    public Plan repairTiming(UUID farm, SourceRef source, String key, TimingRequest request) {
        return guard.execute(farm,true,"PATCH","/work-tasks/time-plans/"+source.type()+"/"+source.id(),key,request,Plan.class,()->{
            valid(request.expectedVersion()!=null && request.expectedVersion()>=0,"Explicit expectedVersion is required");
            if(source.type()!=SourceType.STANDALONE)return repairSourceTiming(farm,source,request);
            valid(request.durationMinutes()==null && request.scheduledTime()==null && request.effectiveFrom()==null,"Standalone timing only accepts busyUntil");
            var task=tasks.get(farm,source.id());
            available(task.sourceType()==SourceType.STANDALONE && (task.status().equals("PLANNED")||task.status().equals("IN_PROGRESS")),"Terminal or source work timing is immutable");
            Window window=new Window(task.scheduledAt(),request.busyUntil());
            Plan plan=planStandaloneAssignment(farm,source.id(),task.assignedMembershipId(),window,request.expectedVersion());
            var slot=times.reserveStandaloneSlot(plan,window);
            var updated=tasks.update(farm,task,new WorkTaskPatch().timeSlotId(slot.id()).timingState(TimingState.RESERVED)
                    .plannedStartsAt(window.startsAt()).plannedEndsAt(window.endsAt()).timePlanVersion(plan.version()));
            UUID actor=guard.authorize(farm,true);
            operations.audit(farm,actor,"TIME_REPAIR",WORK_TASK,source.id(),"Explicit occupied interval; time plan version "+plan.version());
            sync.workTask(actor,updated);
            return plan;
        });
    }

    private Plan repairSourceTiming(UUID farm,SourceRef source,TimingRequest request) {
        valid(request.busyUntil()==null,"Source timing accepts durationMinutes, not busyUntil");
        UUID member; Rule rule; LocalDate effective;
        switch(source.type()) {
            case FEEDING -> {
                valid(request.scheduledTime()==null,"Feeding clock is edited through its schedule");
                var schedule=operations.getFeedSchedule(farm,source.id());
                available(!schedule.status().name().equals("CANCELLED") && (schedule.frequency()==Frequency.DAILY || !schedule.status().name().equals("COMPLETED")),"Terminal feeding timing is immutable");
                valid(request.effectiveFrom()!=null,"Feeding timing requires an explicit effectiveFrom");
                member=schedule.assignedMembershipId();effective=request.effectiveFrom();
                rule=sourceRule(schedule.startDate(),schedule.endDate(),schedule.scheduledTime(),request.durationMinutes(),schedule.frequency()==Frequency.DAILY);
                valid(rule.includes(effective),"effectiveFrom is outside the schedule");
            }
            case CARE -> {
                valid(request.scheduledTime()==null && request.effectiveFrom()==null,"Care timing only accepts durationMinutes");
                var schedule=operations.getCareSchedule(farm,source.id());
                available(schedule.status().name().equals("PLANNED")||schedule.status().name().equals("IN_PROGRESS"),"Terminal care timing is immutable");
                member=schedule.assignedMembershipId();effective=schedule.scheduledAt().toLocalDate();
                rule=sourceRule(effective,effective,schedule.scheduledAt().toLocalTime(),request.durationMinutes(),false);
            }
            case VACCINATION -> {
                valid(request.effectiveFrom()==null,"Vaccination timing uses its scheduled date");
                var schedule=operations.getVaccinationSchedule(farm,source.id());
                available(schedule.status().name().equals("PLANNED")||schedule.status().name().equals("IN_PROGRESS"),"Terminal vaccination timing is immutable");
                member=schedule.assignedMembershipId();effective=schedule.scheduledDate();
                var clock=request.scheduledTime()==null?schedule.scheduledTime():request.scheduledTime();
                rule=sourceRule(effective,effective,clock,request.durationMinutes(),false);
            }
            default -> throw new IllegalArgumentException("Standalone timing has a separate window");
        }
        Plan plan=planSourceAssignment(farm,source,member,rule,effective,request.expectedVersion());
        var taskIds=times.pendingSourceTaskIdsFrom(farm,source,effective);
        valid(taskIds.size()<=10000,"Timing repair exceeds 10000 pending tasks");
        UUID actor=guard.authorize(farm,true);
        for(UUID taskId:taskIds) {
            var task=tasks.get(farm,taskId);
            // A date-only vaccination task keeps its old occurrence identity at midnight.
            Window window=rule.occurrence(task.scheduledAt().toLocalDate());
            var slot=times.reserveSourceSlot(plan,window);
            var updated=tasks.update(farm,task,new WorkTaskPatch().timeSlotId(slot.id()).timingState(TimingState.RESERVED)
                    .plannedStartsAt(window.startsAt()).plannedEndsAt(window.endsAt()).timePlanVersion(plan.version()));
            operations.audit(farm,actor,"TIME_REPAIR",WORK_TASK,taskId,"Explicit source time plan version "+plan.version());
            sync.workTask(actor,updated);
        }
        operations.touchSource(farm,source);
        switch(source.type()) {
            case FEEDING -> {operations.audit(farm,actor,"TIME_REPAIR",Table.FEED_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.feedingSchedule(actor,operations.getFeedSchedule(farm,source.id()));}
            case CARE -> {operations.audit(farm,actor,"TIME_REPAIR",Table.CARE_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.careSchedule(actor,operations.getCareSchedule(farm,source.id()));}
            case VACCINATION -> {operations.audit(farm,actor,"TIME_REPAIR",Table.VACCINATION_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.vaccinationSchedule(actor,operations.getVaccinationSchedule(farm,source.id()));}
            default -> throw new IllegalArgumentException("Not a source schedule");
        }
        return plan;
    }

    public static Rule sourceRule(LocalDate first, LocalDate last, LocalTime start, Integer minutes, boolean daily) {
        valid(minutes != null, "Explicit durationMinutes is required");
        return new Rule(first, last, start, minutes, daily);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan planSourceAssignment(UUID farm, SourceRef source, UUID member, Rule rule, Long expectedVersion) {
        return planSourceAssignment(farm,source,member,rule,rule.firstDate(),expectedVersion,false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan planSourceAssignment(UUID farm, SourceRef source, UUID member, Rule rule, LocalDate effectiveFrom, Long expectedVersion) {
        return planSourceAssignment(farm,source,member,rule,effectiveFrom,expectedVersion,true);
    }

    private Plan planSourceAssignment(UUID farm,SourceRef source,UUID member,Rule rule,LocalDate effectiveFrom,Long expectedVersion,boolean preservePrior) {
        guard.lock(farm, true); policy.assignee(farm, member);
        valid(source.type() != SourceType.STANDALONE && expectedVersion != null, "Explicit source time plan version is required");
        valid(rule.includes(effectiveFrom),"effectiveFrom is outside the rule");
        var previous = times.planForSource(farm, source);
        available(previous.map(p -> p.version() == expectedVersion).orElse(expectedVersion == 0), "Work time plan version conflict");
        available(previous.map(p -> p.executionRoundId() == null).orElse(true), "Grouped timing must be edited through its execution round");
        Plan candidate = new Plan(previous.map(Plan::id).orElseGet(UUID::randomUUID), farm, source, member,
                rule, effectiveFrom, expectedVersion, null);
        if(preservePrior && previous.isPresent()) {
            Plan old=previous.get();Rule prior=times.priorRule(old,effectiveFrom);
            if(prior!=null && Objects.equals(member,old.assignedMembershipId()) && intersects(candidate,new Plan(old.id(),farm,source,member,prior,prior.firstDate(),old.version(),old.executionRoundId())))
                throw new WorkTimeConflictException(Reason.OVERLAP,member,null,List.of(source));
        }
        assertAssignmentAvailable(candidate);
        previous.ifPresent(p -> {
            if(preservePrior)releasePlanFrom(p,effectiveFrom);
            else times.releasePlanSlots(farm,p.id());
        });
        return times.savePlan(candidate, expectedVersion,preservePrior);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan planStandaloneAssignment(UUID farm, UUID task, UUID member, Window window, Long expectedVersion) {
        guard.lock(farm, true); policy.assignee(farm, member);
        SourceRef source = new SourceRef(SourceType.STANDALONE, task);
        var previous = times.planForSource(farm, source);
        long version = expectedVersion == null ? previous.map(Plan::version).orElse(0L) : expectedVersion;
        available(previous.map(p -> p.version() == version).orElse(version == 0), "Work time plan version conflict");
        Plan candidate = new Plan(previous.map(Plan::id).orElseGet(UUID::randomUUID), farm, source, member,
                null, window.startsAt().toLocalDate(), version, null, window);
        assertAssignmentAvailable(candidate);
        previous.ifPresent(p -> times.releasePlanSlots(farm,p.id()));
        return times.savePlan(candidate, version);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertAssignmentAvailable(Plan candidate) {
        var conflict = conflictOf(candidate);
        if (conflict.isPresent()) throw conflict.get();
    }

    /**
     * Whether the person is free for standalone work in this window (bàn giao lô asks before it moves work): the same
     * checks as an assignment, answered instead of thrown, so a busy person never fails the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean standaloneFree(UUID farm, UUID task, UUID member, Window window) {
        SourceRef source = new SourceRef(SourceType.STANDALONE, task);
        var previous = times.planForSource(farm, source);
        Plan candidate = new Plan(previous.map(Plan::id).orElseGet(UUID::randomUUID), farm, source, member,
                null, window.startsAt().toLocalDate(), previous.map(Plan::version).orElse(0L), null, window);
        return conflictOf(candidate).isEmpty();
    }

    /**
     * The worker who was handed work away takes it back (bàn giao lô #31): the task's standalone plan and its reserved
     * slot pass to them, without the owner's lock, when they are free then. Caller holds the farm lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Plan> takeBackStandalone(UUID farm, UUID task, UUID member, Window window) {
        SourceRef source = new SourceRef(SourceType.STANDALONE, task);
        var previous = times.planForSource(farm, source);
        long version = previous.map(Plan::version).orElse(0L);
        Plan candidate = new Plan(previous.map(Plan::id).orElseGet(UUID::randomUUID), farm, source, member,
                null, window.startsAt().toLocalDate(), version, null, window);
        if (conflictOf(candidate).isPresent()) return Optional.empty();
        previous.ifPresent(p -> times.releasePlanSlots(farm, p.id()));
        return Optional.of(times.savePlan(candidate, version));
    }

    private Optional<WorkTimeConflictException> conflictOf(Plan candidate) {
        UUID member = candidate.assignedMembershipId();
        if (member == null) return Optional.empty();
        LocalDate first = candidate.standaloneWindow() != null ? candidate.standaloneWindow().startsAt().toLocalDate()
                : candidate.effectiveFrom();
        LocalDate last = candidate.standaloneWindow() != null ? candidate.standaloneWindow().endsAt().toLocalDate()
                : candidate.rule().lastDate();
        var unknown = unknownSources(candidate.farmId(), member, first, last).stream()
                .filter(source -> !source.equals(candidate.source())).toList();
        if (!unknown.isEmpty()) return Optional.of(new WorkTimeConflictException(Reason.UNVERIFIED, member, candidate.standaloneWindow(), unknown));
        for (Plan other : times.activePlansForMember(candidate.farmId(), member)) {
            if (other.source().equals(candidate.source()) && (other.rule()==null || other.rule().lastDate()==null || !other.rule().lastDate().isBefore(candidate.effectiveFrom()))) continue;
            if (candidate.executionRoundId() != null && candidate.executionRoundId().equals(other.executionRoundId())) continue;
            if (intersects(candidate, other)) {
                return Optional.of(new WorkTimeConflictException(Reason.OVERLAP, member, candidate.standaloneWindow(), List.of(other.source())));
            }
        }
        {
            var slots=candidate.standaloneWindow()!=null?times.slotsOverlapping(candidate.farmId(),member,candidate.standaloneWindow()):times.reservedSlotsForMember(candidate.farmId(),member);
            for (var slot : slots) {
                boolean own=candidate.id().equals(slot.planId()) || (candidate.executionRoundId()!=null && candidate.executionRoundId().equals(slot.roundId()));
                boolean overlap=candidate.standaloneWindow()!=null || ruleHitsWindow(candidate,slot.window(),false);
                if (!own && overlap) {
                    return Optional.of(new WorkTimeConflictException(Reason.OVERLAP, member, candidate.standaloneWindow(), List.of()));
                }
            }
        }
        return Optional.empty();
    }

    private boolean intersects(Plan proposed, Plan existing) {
        if (proposed.standaloneWindow() != null) {
            if (existing.standaloneWindow() != null) return WorkTimeRules.overlaps(proposed.standaloneWindow(), existing.standaloneWindow());
            return ruleHitsWindow(existing, proposed.standaloneWindow(), true);
        }
        if (existing.standaloneWindow() != null) return ruleHitsWindow(proposed, existing.standaloneWindow(), false);
        Rule a = effectiveRule(proposed), b = effectiveRule(existing);
        if (a == null || b == null || !WorkTimeRules.intersects(a, b)) return false;
        for (int offset = -1; offset <= 1; offset++) {
            long first = Math.max(a.firstDate().toEpochDay(), b.firstDate().toEpochDay() - offset);
            long last = Math.min((a.lastDate() == null ? LocalDate.MAX : a.lastDate()).toEpochDay(),
                    (b.lastDate() == null ? LocalDate.MAX : b.lastDate()).toEpochDay() - offset);
            if (first > last) continue;
            LocalDate day = LocalDate.ofEpochDay(first), otherDay = day.plusDays(offset);
            if (!WorkTimeRules.overlaps(a.occurrence(day), b.occurrence(otherDay))) continue;
            int examined = 0;
            while (day.toEpochDay() <= last) {
                if (!released(existing, otherDay, b.occurrence(otherDay))) return true;
                if (++examined > 10_000) throw new WorkTimeConflictException(Reason.UNVERIFIED, proposed.assignedMembershipId(), null, List.of(existing.source()));
                if (day.toEpochDay() == last) break;
                day = day.plusDays(1); otherDay = otherDay.plusDays(1);
            }
        }
        return false;
    }
    private Rule effectiveRule(Plan plan) {
        Rule rule = plan.rule();
        if (rule == null) return null;
        LocalDate first = rule.firstDate().isBefore(plan.effectiveFrom()) ? plan.effectiveFrom() : rule.firstDate();
        if (rule.lastDate() != null && rule.lastDate().isBefore(first)) return null;
        return new Rule(first, rule.lastDate(), rule.startTime(), rule.durationMinutes(), rule.daily());
    }
    private boolean ruleHitsWindow(Plan plan, Window window, boolean considerReleased) {
        Rule rule = effectiveRule(plan);
        if (rule == null) return false;
        for (LocalDate day = window.startsAt().toLocalDate().minusDays(1); !day.isAfter(window.endsAt().toLocalDate()); day = day.plusDays(1)) {
            if (rule.includes(day)) {
                Window occurrence = rule.occurrence(day);
                if (WorkTimeRules.overlaps(occurrence, window) && (!considerReleased || !released(plan, day, occurrence))) return true;
            }
        }
        return false;
    }
    private boolean released(Plan plan, LocalDate day, Window window) {
        UUID owner = plan.executionRoundId() == null ? plan.id() : plan.executionRoundId();
        return Boolean.TRUE.equals(times.releasedOccurrence(plan.farmId(),owner,day,window));
    }

    /** All missing active source plans in the relevant date domain; caller bounds the visible diagnostics. */
    public List<SourceRef> unknownSources(UUID farm, UUID member, LocalDate first, LocalDate last) {
        var missing = times.missingActiveSources(farm,member,first,last);
        var result=new ArrayList<>(missing.stream().filter(source->source.type()!=SourceType.FEEDING || !times.priorCoverageKnown(farm,source,first,last)).toList());
        result.addAll(times.replanRequiredSources(farm,member,first,last));
        return result.stream().distinct().toList();
    }

    /** Availability reads a bounded employee page, never one policy query per employee/source. */
    public Map<UUID,List<SourceRef>> unknownSourcesForMembers(UUID farm,List<UUID> members,LocalDate first,LocalDate last) {
        if(members.isEmpty())return Map.of();
        var missing=times.missingActiveSourcesForMembers(farm,members,first,last);
        var known=missing.values().stream().flatMap(List::stream).anyMatch(source->source.type()==SourceType.FEEDING)
                ?times.priorCoverageKnownForMembers(farm,members,first,last):Set.<SourceRef>of();
        var replans=times.replanRequiredSourcesForMembers(farm,members,first,last);
        Map<UUID,List<SourceRef>> result=new LinkedHashMap<>();
        for(UUID member:members) {
            var unknown=new ArrayList<>(missing.getOrDefault(member,List.of()).stream()
                    .filter(source->source.type()!=SourceType.FEEDING || !known.contains(source)).toList());
            unknown.addAll(replans.getOrDefault(member,List.of()));
            result.put(member,unknown.stream().distinct().toList());
        }
        return result;
    }
}
