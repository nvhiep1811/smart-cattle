package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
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
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import java.util.Objects;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundView;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.ExecutionRound;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingResult;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.common.sync.ScopeVersionUpdater;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException.Reason;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;

/** One farm-serialized policy, shared by planned source writers; never called to reject actual facts. */
@Service
@RequiredArgsConstructor
public class WorkTimeService {
    private final WorkTimeRepository times;
    private final CattleCommandGuard guard;
    private final OperationsPolicy policy;
    private final JdbcTemplate jdbc;
    private final OperationsRepository operations;
    private final WorkTaskRepository tasks;
    private final OperationsChangePublisher sync;
    private final ScopeVersionUpdater scopeVersions;
    private final WorkNotificationRepository notifications;

    public SourceRef sourceOf(WorkTask task) {
        UUID id=switch(task.sourceType()) {case STANDALONE->task.id();case FEEDING->task.feedingScheduleId();case CARE->task.careScheduleId();case VACCINATION->task.vaccinationScheduleId();};
        return new SourceRef(task.sourceType(),id);
    }
    public Optional<Plan> approvedOccurrence(UUID farm,SourceRef source,LocalDate date) {
        return times.planForOccurrence(farm,source,date);
    }

    /** Actual writers merge these facts into their single optimistic task mutation. */
    @Transactional(propagation=Propagation.MANDATORY)
    public Map<String,Object> timingChanges(WorkTask task,String state,UUID member,LocalDateTime at,boolean explicitReplan) {
        return timingChanges(task,state,member,at,explicitReplan,false);
    }
    private Map<String,Object> timingChanges(WorkTask task,String state,UUID member,LocalDateTime at,boolean explicitReplan,boolean initial) {
        boolean terminal=state.equals("COMPLETED")||state.equals("CANCELLED");
        boolean wasTerminal=task.status().equals("COMPLETED")||task.status().equals("CANCELLED");
        if(wasTerminal && terminal && !initial)return Map.of(); // Immutable terminal snapshots.
        if(!terminal && !explicitReplan && !initial && (wasTerminal || task.timingState()==TimingState.REPLAN_REQUIRED)) {
            if(task.plannedStartsAt()==null)return Map.of();
            return values("timing_state","REPLAN_REQUIRED");
        }
        if(terminal && task.timeSlotId()!=null) {
            if(task.executionRoundId()==null || roundCompleted(task.farmId(),task.executionRoundId(),task.scheduledAt().toLocalDate())) {
                times.releaseSlot(task.farmId(),task.timeSlotId());
                return values("timing_state","RELEASED");
            }
            return Map.of(); // Another child still owns the shared round reservation.
        }
        if(state.equals("CANCELLED"))return Map.of(); // Do not invent a cancelled task's missing past slot.
        var maybe=times.planForOccurrence(task.farmId(),sourceOf(task),at.toLocalDate());
        if(maybe.isEmpty() || maybe.get().assignedMembershipId()==null)return Map.of();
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

    private Map<String,Object> snapshot(Plan plan,Window window,UUID slot,TimingState state) {
        return values("time_slot_id",slot,"timing_state",state.name(),"planned_starts_at",window.startsAt(),"planned_ends_at",window.endsAt(),
                "time_plan_version",plan.version(),"execution_round_id",plan.executionRoundId());
    }

    private boolean roundCompleted(UUID farm,UUID round,LocalDate date) {
        var children=times.plansForRoundOccurrence(farm,round,date);
        if(children.isEmpty())return false;
        for(var child:children) {
            boolean done=Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from feeding_schedules s where s.farm_id=? and s.id=? and
                        (s.status='CANCELLED' or exists(select 1 from daily_feed_logs l where l.farm_id=s.farm_id
                          and l.schedule_id=s.id and l.occurrence_at=? and l.status='ACTIVE')))
                    """,Boolean.class,farm,child.source().id(),child.rule().occurrence(date).startsAt()));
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
        if(!changes.isEmpty())operations.update(WORK_TASK,farm,id,changes);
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
    private boolean timingDiffers(WorkTask task,Map<String,Object> changes) {
        var current=values("time_slot_id",task.timeSlotId(),"timing_state",task.timingState().name(),"planned_starts_at",task.plannedStartsAt(),"planned_ends_at",task.plannedEndsAt(),
                "time_plan_version",task.timePlanVersion(),"execution_round_id",task.executionRoundId(),"assigned_membership_id",task.assignedMembershipId());
        return changes.entrySet().stream().anyMatch(e->!Objects.equals(current.get(e.getKey()),e.getValue()));
    }
    public void notifyTiming(WorkTask task) {
        if(task.timingState()==TimingState.REPLAN_REQUIRED && !task.status().equals("COMPLETED") && !task.status().equals("CANCELLED"))notifications.replanRequired(task.farmId(),task.id());
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void publishReleasedSiblings(WorkTask task,UUID actor) {
        if(task.timeSlotId()==null || task.executionRoundId()==null)return;
        boolean released=Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from work_time_slots where farm_id=? and id=? and state='RELEASED')",Boolean.class,task.farmId(),task.timeSlotId()));
        if(!released)return;
        publishReleasedSlotSnapshots(task.farmId(),task.timeSlotId(),actor);
    }

    /** Source cancellation must also finish a shared occurrence whose last child has no task yet. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void releaseCancelledFeedingOccurrences(UUID farm,UUID source,UUID actor) {
        var slots=jdbc.queryForList("""
                select s.id,s.round_id,s.occurrence_at from work_time_slots s
                where s.farm_id=? and s.state='RESERVED' and s.round_id is not null
                  and exists(select 1 from work_time_plans p where p.farm_id=s.farm_id and p.feeding_schedule_id=?
                    and (p.execution_round_id=s.round_id or exists(select 1 from work_time_plan_history h
                      where h.farm_id=p.farm_id and h.plan_id=p.id and h.execution_round_id=s.round_id
                        and h.first_date<=s.occurrence_at::date and h.last_date>=s.occurrence_at::date)))
                order by s.occurrence_at,s.id limit 10001
                """,farm,source);
        valid(slots.size()<=10000,"Source cancellation exceeds 10000 shared reservations");
        for(var slot:slots) {
            UUID id=(UUID)slot.get("id"),round=(UUID)slot.get("round_id");
            LocalDate day=((Timestamp)slot.get("occurrence_at")).toLocalDateTime().toLocalDate();
            if(roundCompleted(farm,round,day)) {
                times.releaseSlot(farm,id);
                publishReleasedSlotSnapshots(farm,id,actor);
            }
        }
    }

    private void publishReleasedSlotSnapshots(UUID farm,UUID slot,UUID actor) {
        var ids=jdbc.query("select id from work_tasks where farm_id=? and time_slot_id=? and timing_state='RESERVED' and status in ('COMPLETED','CANCELLED')",
                (row,index)->row.getObject(1,UUID.class),farm,slot);
        for(UUID id:ids) {
            var old=tasks.get(farm,id);var updated=tasks.update(farm,old,values("timing_state","RELEASED"));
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
            var ids=jdbc.query("select id from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at::date>=? and status='PLANNED' order by scheduled_at,id limit 10001",
                    (row,index)->row.getObject(1,UUID.class),plan.farmId(),plan.source().id(),from);
            valid(ids.size()<=10000,"Round replan exceeds 10000 existing tasks");
            Set<LocalDate> dates=new TreeSet<>();dates.add(from);
            for(UUID id:ids) {
                var old=tasks.get(plan.farmId(),id);LocalDate date=old.scheduledAt().toLocalDate();dates.add(date);
                var desired=plan.rule().occurrence(date).startsAt();
                if(!old.scheduledAt().equals(desired)) {
                    var changes=values("status","CANCELLED");changes.putAll(timingChanges(old,"CANCELLED",old.assignedMembershipId(),old.scheduledAt(),false));
                    var updated=tasks.update(plan.farmId(),old,changes);operations.audit(plan.farmId(),actor,"ROUND_REPLAN",WORK_TASK,id,"Replaced untouched occurrence identity");sync.workTask(actor,updated);
                }else {
                    var changes=values("assigned_membership_id",plan.assignedMembershipId());changes.putAll(timingChanges(old,"PLANNED",plan.assignedMembershipId(),desired,true));
                    boolean memberChanged=!Objects.equals(old.assignedMembershipId(),plan.assignedMembershipId());
                    if(memberChanged || timingDiffers(old,changes)) {
                        var updated=tasks.update(plan.farmId(),old,changes);operations.audit(plan.farmId(),actor,"ROUND_REPLAN",WORK_TASK,id,"Explicit round placement");
                        if(memberChanged)notifications.assigned(plan.farmId(),id);sync.workTask(actor,updated);
                    }
                }
            }
            for(var date:dates) {
                var at=plan.rule().occurrence(date).startsAt();
                var existingStates=jdbc.queryForList("select status from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",String.class,plan.farmId(),plan.source().id(),at);
                if(!existingStates.isEmpty()) {
                    available(existingStates.stream().allMatch("PLANNED"::equals),"A historical occurrence identity cannot be reused; choose another explicit clock");
                    continue;
                }
                UUID id=UUID.randomUUID();operations.insert(WORK_TASK,values("id",id,"farm_id",plan.farmId(),"feeding_schedule_id",plan.source().id(),"scheduled_at",at,"assigned_membership_id",plan.assignedMembershipId(),"status","PLANNED","created_by",actor));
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
                var source=new SourceRef(SourceType.FEEDING,id);var schedule=operations.get(Table.FEED_SCHEDULE,farm,id,FeedSchedule.class);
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
                var schedule=operations.get(Table.FEED_SCHEDULE,farm,old.source().id(),FeedSchedule.class);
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
            var releasedSlots=jdbc.queryForList("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and round_id=? and state='RESERVED' and occurrence_at::date>=? returning id",UUID.class,farm,id,request.effectiveFrom());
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
        available(!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at::date>=?)
                    or exists(select 1 from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at::date>=? and status in ('IN_PROGRESS','COMPLETED'))
                """,Boolean.class,farm,schedule.id(),from,farm,schedule.id(),from)),"Performed source occurrences cannot be grouped or split");
    }

    private void releasePlanFrom(Plan old,LocalDate from) {
        jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and plan_id=? and state='RESERVED' and occurrence_at::date>=?",old.farmId(),old.id(),from);
    }

    private void publishFeedingPlacement(UUID farm,Plan plan,UUID actor,boolean split) {
        var before=operations.get(Table.FEED_SCHEDULE,farm,plan.source().id(),FeedSchedule.class);
        var changes=values("assigned_membership_id",plan.assignedMembershipId(),"updated_at",Timestamp.from(Instant.now()));
        if(split)changes.put("scheduled_time",plan.rule().startTime());
        operations.update(Table.FEED_SCHEDULE,farm,plan.source().id(),changes);
        if(!Objects.equals(before.assignedMembershipId(),plan.assignedMembershipId())) {
            if(before.assignedMembershipId()!=null)scopeVersions.touch(farm,before.assignedMembershipId());
            scopeVersions.touch(farm,plan.assignedMembershipId());
        }
        operations.audit(farm,actor,split?"ROUND_SPLIT":"ROUND_GROUP",Table.FEED_SCHEDULE,plan.source().id(),"Time plan version "+plan.version());
        sync.feedingSchedule(actor,operations.get(Table.FEED_SCHEDULE,farm,plan.source().id(),FeedSchedule.class));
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
            var updated=tasks.update(farm,task,values("time_slot_id",slot.id(),"timing_state","RESERVED","planned_starts_at",window.startsAt(),"planned_ends_at",window.endsAt(),"time_plan_version",plan.version()));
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
                var schedule=operations.get(Table.FEED_SCHEDULE,farm,source.id(),FeedSchedule.class);
                available(!schedule.status().name().equals("CANCELLED") && (schedule.frequency()==Frequency.DAILY || !schedule.status().name().equals("COMPLETED")),"Terminal feeding timing is immutable");
                valid(request.effectiveFrom()!=null,"Feeding timing requires an explicit effectiveFrom");
                member=schedule.assignedMembershipId();effective=request.effectiveFrom();
                rule=sourceRule(schedule.startDate(),schedule.endDate(),schedule.scheduledTime(),request.durationMinutes(),schedule.frequency()==Frequency.DAILY);
                valid(rule.includes(effective),"effectiveFrom is outside the schedule");
            }
            case CARE -> {
                valid(request.scheduledTime()==null && request.effectiveFrom()==null,"Care timing only accepts durationMinutes");
                var schedule=operations.get(Table.CARE_SCHEDULE,farm,source.id(),CareSchedule.class);
                available(schedule.status().name().equals("PLANNED")||schedule.status().name().equals("IN_PROGRESS"),"Terminal care timing is immutable");
                member=schedule.assignedMembershipId();effective=schedule.scheduledAt().toLocalDate();
                rule=sourceRule(effective,effective,schedule.scheduledAt().toLocalTime(),request.durationMinutes(),false);
            }
            case VACCINATION -> {
                valid(request.effectiveFrom()==null,"Vaccination timing uses its scheduled date");
                var schedule=operations.get(Table.VACCINATION_SCHEDULE,farm,source.id(),VaccinationSchedule.class);
                available(schedule.status().name().equals("PLANNED")||schedule.status().name().equals("IN_PROGRESS"),"Terminal vaccination timing is immutable");
                member=schedule.assignedMembershipId();effective=schedule.scheduledDate();
                var clock=request.scheduledTime()==null?schedule.scheduledTime():request.scheduledTime();
                rule=sourceRule(effective,effective,clock,request.durationMinutes(),false);
            }
            default -> throw new IllegalArgumentException("Standalone timing has a separate window");
        }
        Plan plan=planSourceAssignment(farm,source,member,rule,effective,request.expectedVersion());
        var taskIds=jdbc.query("select id from work_tasks where farm_id=? and "+sourceColumn(source.type())+"=? and scheduled_at::date>=? and status in ('PLANNED','IN_PROGRESS') order by scheduled_at,id limit 10001",
                (row,index)->row.getObject(1,UUID.class),farm,source.id(),effective);
        valid(taskIds.size()<=10000,"Timing repair exceeds 10000 pending tasks");
        UUID actor=guard.authorize(farm,true);
        for(UUID taskId:taskIds) {
            var task=tasks.get(farm,taskId);
            // A date-only vaccination task keeps its old occurrence identity at midnight.
            Window window=rule.occurrence(task.scheduledAt().toLocalDate());
            var slot=times.reserveSourceSlot(plan,window);
            var updated=tasks.update(farm,task,values("time_slot_id",slot.id(),"timing_state","RESERVED","planned_starts_at",window.startsAt(),"planned_ends_at",window.endsAt(),"time_plan_version",plan.version()));
            operations.audit(farm,actor,"TIME_REPAIR",WORK_TASK,taskId,"Explicit source time plan version "+plan.version());
            sync.workTask(actor,updated);
        }
        Table sourceTable=switch(source.type()) {case FEEDING->Table.FEED_SCHEDULE;case CARE->Table.CARE_SCHEDULE;case VACCINATION->Table.VACCINATION_SCHEDULE;case STANDALONE->throw new IllegalArgumentException("Not a source schedule");};
        operations.update(sourceTable,farm,source.id(),values("updated_at",Timestamp.from(Instant.now())));
        switch(source.type()) {
            case FEEDING -> {operations.audit(farm,actor,"TIME_REPAIR",Table.FEED_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.feedingSchedule(actor,operations.get(Table.FEED_SCHEDULE,farm,source.id(),FeedSchedule.class));}
            case CARE -> {operations.audit(farm,actor,"TIME_REPAIR",Table.CARE_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.careSchedule(actor,operations.get(Table.CARE_SCHEDULE,farm,source.id(),CareSchedule.class));}
            case VACCINATION -> {operations.audit(farm,actor,"TIME_REPAIR",Table.VACCINATION_SCHEDULE,source.id(),"Time plan version "+plan.version());sync.vaccinationSchedule(actor,operations.get(Table.VACCINATION_SCHEDULE,farm,source.id(),VaccinationSchedule.class));}
            default -> throw new IllegalArgumentException("Not a source schedule");
        }
        return plan;
    }

    private String sourceColumn(SourceType type) {
        return switch(type) {case FEEDING->"feeding_schedule_id";case CARE->"care_schedule_id";case VACCINATION->"vaccination_schedule_id";case STANDALONE->"id";};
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
            else jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and plan_id=? and state='RESERVED'",farm,p.id());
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
        previous.ifPresent(p -> jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and plan_id=? and state='RESERVED'", farm, p.id()));
        return times.savePlan(candidate, version);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertAssignmentAvailable(Plan candidate) {
        UUID member = candidate.assignedMembershipId();
        if (member == null) return;
        LocalDate first = candidate.standaloneWindow() != null ? candidate.standaloneWindow().startsAt().toLocalDate()
                : candidate.effectiveFrom();
        LocalDate last = candidate.standaloneWindow() != null ? candidate.standaloneWindow().endsAt().toLocalDate()
                : candidate.rule().lastDate();
        var unknown = unknownSources(candidate.farmId(), member, first, last).stream()
                .filter(source -> !source.equals(candidate.source())).toList();
        if (!unknown.isEmpty()) throw new WorkTimeConflictException(Reason.UNVERIFIED, member, candidate.standaloneWindow(), unknown);
        for (Plan other : times.activePlansForMember(candidate.farmId(), member)) {
            if (other.source().equals(candidate.source()) && (other.rule()==null || other.rule().lastDate()==null || !other.rule().lastDate().isBefore(candidate.effectiveFrom()))) continue;
            if (candidate.executionRoundId() != null && candidate.executionRoundId().equals(other.executionRoundId())) continue;
            if (intersects(candidate, other)) {
                throw new WorkTimeConflictException(Reason.OVERLAP, member, candidate.standaloneWindow(), List.of(other.source()));
            }
        }
        {
            var slots=candidate.standaloneWindow()!=null?times.slotsOverlapping(candidate.farmId(),member,candidate.standaloneWindow()):times.reservedSlotsForMember(candidate.farmId(),member);
            for (var slot : slots) {
                boolean own=candidate.id().equals(slot.planId()) || (candidate.executionRoundId()!=null && candidate.executionRoundId().equals(slot.roundId()));
                boolean overlap=candidate.standaloneWindow()!=null || ruleHitsWindow(candidate,slot.window(),false);
                if (!own && overlap) {
                    throw new WorkTimeConflictException(Reason.OVERLAP, member, candidate.standaloneWindow(), List.of());
                }
            }
        }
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
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from work_time_slots where farm_id=? and (plan_id=? or round_id=?)
                and state='RELEASED' and occurrence_at::date=? and starts_at=? and ends_at=?)
                """, Boolean.class, plan.farmId(), owner, owner, day, window.startsAt(), window.endsAt()));
    }

    /** All missing active source plans in the relevant date domain; caller bounds the visible diagnostics. */
    public List<SourceRef> unknownSources(UUID farm, UUID member, LocalDate first, LocalDate last) {
        var missing = jdbc.query("""
                select type,id from (
                  select 'STANDALONE' as type,t.id,t.scheduled_at::date as first_day,t.scheduled_at::date as last_day
                  from work_tasks t left join work_time_plans p on p.farm_id=t.farm_id and p.work_task_id=t.id
                  where t.farm_id=? and t.assigned_membership_id=? and t.source_type='STANDALONE' and t.status in ('PLANNED','IN_PROGRESS')
                  and (p.id is null or (p.first_date is null and p.standalone_starts_at is null))
                  union all
                  select 'FEEDING',f.id,f.start_date,case when p.first_date is not null then least(coalesce(f.end_date,p.effective_from-1),p.effective_from-1)
                    when f.frequency='DAILY' then f.end_date else f.start_date end
                  from feeding_schedules f left join work_time_plans p on p.farm_id=f.farm_id and p.feeding_schedule_id=f.id
                  where f.farm_id=? and f.assigned_membership_id=? and f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')
                  and (p.id is null or p.first_date is null or p.effective_from>f.start_date)
                  union all
                  select 'CARE',c.id,c.scheduled_at::date,c.scheduled_at::date
                  from care_schedules c left join work_time_plans p on p.farm_id=c.farm_id and p.care_schedule_id=c.id
                  where c.farm_id=? and c.assigned_membership_id=? and c.status in ('PLANNED','IN_PROGRESS') and (p.id is null or p.first_date is null)
                  union all
                  select 'VACCINATION',v.id,v.scheduled_date,v.scheduled_date
                  from vaccination_schedules v left join work_time_plans p on p.farm_id=v.farm_id and p.vaccination_schedule_id=v.id
                  where v.farm_id=? and v.assigned_membership_id=? and v.status in ('PLANNED','IN_PROGRESS') and (p.id is null or p.first_date is null)
                ) missing where (last_day is null or last_day>=?::date-1) and (?::date is null or first_day<=?::date+1)
                order by type,id
                """, (row, index) -> new SourceRef(SourceType.valueOf(row.getString("type")), row.getObject("id", UUID.class)),
                farm, member, farm, member, farm, member, farm, member, first, last, last);
        var result=new ArrayList<>(missing.stream().filter(source->source.type()!=SourceType.FEEDING || !times.priorCoverageKnown(farm,source,first,last)).toList());
        result.addAll(jdbc.query("""
                select source_type,coalesce(feeding_schedule_id,care_schedule_id,vaccination_schedule_id,id) source_id from work_tasks
                where farm_id=? and assigned_membership_id=? and status in ('PLANNED','IN_PROGRESS') and timing_state='REPLAN_REQUIRED'
                  and coalesce(planned_ends_at,scheduled_at)::date>=?::date-1
                  and (?::date is null or coalesce(planned_starts_at,scheduled_at)::date<=?::date+1)
                """,(row,index)->new SourceRef(SourceType.valueOf(row.getString(1)),row.getObject(2,UUID.class)),farm,member,first,last,last));
        return result.stream().distinct().toList();
    }
}
