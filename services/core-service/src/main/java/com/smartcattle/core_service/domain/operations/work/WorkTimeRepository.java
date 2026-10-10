package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Slot;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SlotState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.ExecutionRound;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SlotAttempt;
import org.postgresql.util.PSQLException;
import org.springframework.jdbc.core.ConnectionCallback;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

/** All identifiers are tenant-scoped; writers must already hold the existing farm command lock. */
@Repository
@RequiredArgsConstructor
public class WorkTimeRepository {
    private final JdbcTemplate jdbc;

    public List<Plan> plansForMember(UUID farm, UUID member) {
        return jdbc.query("select * from work_time_plans where farm_id=? and assigned_membership_id=? order by id",
                this::plan, farm, member);
    }

    public List<Plan> activePlansForMember(UUID farm, UUID member) {
        return activePlansForMember(farm,member,null,null);
    }
    /** Preflight bounds historical coverage as well as recurrence expansion. */
    public List<Plan> activePlansForMember(UUID farm,UUID member,LocalDate first,LocalDate last) {
        String currentBounds=first==null?"":" and coalesce(p.standalone_starts_at::date,p.effective_from)<=? and (coalesce(p.standalone_ends_at::date,p.last_date) is null or coalesce(p.standalone_ends_at::date,p.last_date)>=?)";
        String historyBounds=first==null?"":" and h.first_date<=? and h.last_date>=?";
        String cap=first==null?"":" limit 10001";
        var args=new ArrayList<Object>(List.of(farm,member));if(first!=null)args.addAll(List.of(last,first.minusDays(1)));
        var result=new ArrayList<>(jdbc.query("""
                select p.* from work_time_plans p
                left join work_tasks t on t.farm_id=p.farm_id and t.id=p.work_task_id
                left join feeding_schedules f on f.farm_id=p.farm_id and f.id=p.feeding_schedule_id
                left join care_schedules c on c.farm_id=p.farm_id and c.id=p.care_schedule_id
                left join vaccination_schedules v on v.farm_id=p.farm_id and v.id=p.vaccination_schedule_id
                where p.farm_id=? and p.assigned_membership_id=? and (
                    t.status in ('PLANNED','IN_PROGRESS') or
                    (f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')) or
                    c.status in ('PLANNED','IN_PROGRESS') or v.status in ('PLANNED','IN_PROGRESS'))
                """+currentBounds+" order by p.id"+cap, this::plan, args.toArray()));
        result.addAll(jdbc.query("""
                select p.*,h.first_date prior_first,h.last_date prior_last,h.start_time prior_time,
                       h.duration_minutes prior_duration,h.daily prior_daily,h.assigned_membership_id prior_member,
                       h.execution_round_id prior_round,h.version prior_version
                from work_time_plan_history h join work_time_plans p on p.farm_id=h.farm_id and p.id=h.plan_id
                left join work_tasks t on t.farm_id=p.farm_id and t.id=p.work_task_id
                left join feeding_schedules f on f.farm_id=p.farm_id and f.id=p.feeding_schedule_id
                left join care_schedules c on c.farm_id=p.farm_id and c.id=p.care_schedule_id
                left join vaccination_schedules v on v.farm_id=p.farm_id and v.id=p.vaccination_schedule_id
                where h.farm_id=? and h.assigned_membership_id=? and (
                    t.status in ('PLANNED','IN_PROGRESS') or
                    (f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')) or
                    c.status in ('PLANNED','IN_PROGRESS') or v.status in ('PLANNED','IN_PROGRESS'))
                """+historyBounds+" order by h.first_date,h.id"+cap,(row,index)->{
                    Plan current=plan(row,index);
                    Rule prior=new Rule(row.getObject("prior_first",LocalDate.class),row.getObject("prior_last",LocalDate.class),
                            row.getObject("prior_time",LocalTime.class),row.getInt("prior_duration"),row.getBoolean("prior_daily"));
                    return new Plan(current.id(),farm,current.source(),row.getObject("prior_member",UUID.class),prior,prior.firstDate(),
                            row.getLong("prior_version"),row.getObject("prior_round",UUID.class));
                },args.toArray()));
        if(first!=null && result.size()>10000)throw new WorkTimeConflictException(Reason.UNVERIFIED,member,null,List.of());
        return result;
    }

    /** Whether a candidate's potentially unknown prior date domain is entirely accounted for. */
    public boolean priorCoverageKnown(UUID farm,SourceRef source,LocalDate first,LocalDate last) {
        var current=planForSource(farm,source);
        if(current.isEmpty() || current.get().rule()==null)return false;
        LocalDate sourceFirst=jdbc.queryForObject("select start_date from feeding_schedules where farm_id=? and id=?",LocalDate.class,farm,source.id());
        LocalDate from=first.minusDays(1).isAfter(sourceFirst)?first.minusDays(1):sourceFirst;
        LocalDate until=current.get().effectiveFrom().minusDays(1);
        if(last!=null && last.plusDays(1).isBefore(until))until=last.plusDays(1);
        if(from.isAfter(until))return true;
        var ranges=jdbc.query("select first_date,last_date from work_time_plan_history where farm_id=? and plan_id=? and last_date>=? and first_date<=? order by first_date,last_date",
                (row,index)->new LocalDate[]{row.getObject(1,LocalDate.class),row.getObject(2,LocalDate.class)},farm,current.get().id(),from,until);
        LocalDate cursor=from;
        for(var range:ranges) {
            if(range[0].isAfter(cursor))return false;
            if(!range[1].isBefore(until))return true;
            if(!range[1].isBefore(cursor))cursor=range[1].plusDays(1);
        }
        return false;
    }

    public Optional<Plan> planForSource(UUID farm, SourceRef source) {
        return jdbc.query("select * from work_time_plans where farm_id=? and " + sourceColumn(source.type()) + "=?",
                this::plan, farm, source.id()).stream().findFirst();
    }

    /** Resolve approved coverage at the occurrence, not the source's latest raw assignment/clock. */
    public Optional<Plan> planForOccurrence(UUID farm,SourceRef source,LocalDate date) {
        var current=planForSource(farm,source);
        if(current.isEmpty())return Optional.empty();
        var p=current.get();
        if(p.standaloneWindow()!=null)return current;
        if(p.rule()!=null && !date.isBefore(p.effectiveFrom()) && p.rule().includes(date))return current;
        return jdbc.query("select * from work_time_plan_history where farm_id=? and plan_id=? and first_date<=? and last_date>=? order by first_date desc limit 1",
                (row,index)->new Plan(p.id(),farm,source,row.getObject("assigned_membership_id",UUID.class),
                        new Rule(row.getObject("first_date",LocalDate.class),row.getObject("last_date",LocalDate.class),row.getObject("start_time",LocalTime.class),row.getInt("duration_minutes"),row.getBoolean("daily")),
                        row.getObject("first_date",LocalDate.class),row.getLong("version"),row.getObject("execution_round_id",UUID.class)),farm,p.id(),date,date).stream().findFirst();
    }

    public List<Plan> plansForRoundOccurrence(UUID farm,UUID round,LocalDate date) {
        var ids=jdbc.query("""
                select feeding_schedule_id id from work_time_plans where farm_id=? and execution_round_id=?
                union select p.feeding_schedule_id from work_time_plan_history h join work_time_plans p on p.farm_id=h.farm_id and p.id=h.plan_id
                where h.farm_id=? and h.execution_round_id=? and h.first_date<=? and h.last_date>=?
                """,(row,index)->row.getObject(1,UUID.class),farm,round,farm,round,date,date);
        return ids.stream().map(id->planForOccurrence(farm,new SourceRef(SourceType.FEEDING,id),date))
                .flatMap(Optional::stream).filter(p->round.equals(p.executionRoundId())).toList();
    }

    public List<Slot> reservedSlotsForMember(UUID farm,UUID member) {
        return jdbc.query("select * from work_time_slots where farm_id=? and assigned_membership_id=? and state='RESERVED' order by starts_at,id",this::slot,farm,member);
    }

    public List<Slot> slotsForPeriod(UUID farm,UUID member,LocalDateTime from,LocalDateTime until) {
        var rows=jdbc.query("select * from work_time_slots where farm_id=? and assigned_membership_id=? and starts_at<? and ends_at>? order by starts_at,id limit 10001",this::slot,farm,member,until,from);
        if(rows.size()>10000)throw new WorkTimeConflictException(Reason.UNVERIFIED,member,null,List.of());
        return rows;
    }

    public Optional<Slot> occurrenceSlot(Plan plan,Window window) {
        return jdbc.query("select * from work_time_slots where farm_id=? and (plan_id=? or round_id=?) and occurrence_at=?",
                this::slot,plan.farmId(),plan.executionRoundId()==null?plan.id():null,plan.executionRoundId(),window.startsAt()).stream().findFirst();
    }

    /** Only this exact exclusion is recoverable; restore the JDBC transaction before returning. */
    @Transactional(propagation=Propagation.MANDATORY)
    public SlotAttempt acquireOccurrence(Plan plan,Window window,boolean completed,boolean explicitReplan) {
        var existing=occurrenceSlot(plan,window);
        if(existing.isPresent()) {
            var old=existing.get();
            if(!explicitReplan && (!old.window().equals(window) || !old.assignedMembershipId().equals(plan.assignedMembershipId())
                    || (old.state()==SlotState.RELEASED && !completed)))return new SlotAttempt(old,Reason.REPLAN_REQUIRED);
            if(!explicitReplan) {
                if(completed)releaseSlot(plan.farmId(),old.id());
                return new SlotAttempt(occurrenceSlot(plan,window).orElseThrow(),null);
            }
        }
        UUID id=existing.map(Slot::id).orElseGet(UUID::randomUUID);
        String state=completed?"RELEASED":"RESERVED";
        Boolean written=jdbc.execute((ConnectionCallback<Boolean>) connection->{
            var savepoint=connection.setSavepoint();
            try {
                String sql=existing.isEmpty()?"insert into work_time_slots(id,farm_id,plan_id,round_id,assigned_membership_id,occurrence_at,starts_at,ends_at,state,released_at) values (?,?,?,?,?,?,?,?,?,case when ?='RELEASED' then now() else null end)":
                        "update work_time_slots set assigned_membership_id=?,starts_at=?,ends_at=?,state=?,released_at=case when ?='RELEASED' then now() else null end where farm_id=? and id=?";
                try(var statement=connection.prepareStatement(sql)) {
                    Object[] arguments=existing.isEmpty()?new Object[]{id,plan.farmId(),plan.executionRoundId()==null?plan.id():null,plan.executionRoundId(),plan.assignedMembershipId(),window.startsAt(),window.startsAt(),window.endsAt(),state,state}:
                            new Object[]{plan.assignedMembershipId(),window.startsAt(),window.endsAt(),state,state,plan.farmId(),id};
                    for(int i=0;i<arguments.length;i++)statement.setObject(i+1,arguments[i]);
                    statement.executeUpdate();
                }
                return true;
            }catch(SQLException e) {
                connection.rollback(savepoint);
                if(e instanceof PSQLException pg && "23P01".equals(pg.getSQLState()) && pg.getServerErrorMessage()!=null
                        && "ex_work_time_member_no_overlap".equals(pg.getServerErrorMessage().getConstraint()))return false;
                throw e;
            }finally{connection.releaseSavepoint(savepoint);}
        });
        return Boolean.TRUE.equals(written)?new SlotAttempt(occurrenceSlot(plan,window).orElseThrow(),null):new SlotAttempt(null,Reason.OVERLAP);
    }

    public ExecutionRound round(UUID farm,UUID id) {
        return jdbc.query("select * from work_execution_rounds where farm_id=? and id=?",(row,index)->new ExecutionRound(
                row.getObject("id",UUID.class),farm,row.getObject("assigned_membership_id",UUID.class),
                new Rule(row.getObject("first_date",LocalDate.class),row.getObject("last_date",LocalDate.class),row.getObject("start_time",LocalTime.class),row.getInt("duration_minutes"),row.getBoolean("daily")),
                row.getObject("effective_from",LocalDate.class),row.getLong("version")),farm,id).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    public List<Plan> plansForRound(UUID farm,UUID id) {
        return jdbc.query("select * from work_time_plans where farm_id=? and execution_round_id=? order by id",this::plan,farm,id);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public ExecutionRound createRound(ExecutionRound requested) {
        Rule r=requested.rule();
        jdbc.update("""
                insert into work_execution_rounds(id,farm_id,assigned_membership_id,first_date,last_date,start_time,duration_minutes,daily,effective_from,version)
                values (?,?,?,?,?,?,?,?,?,1)
                """,requested.id(),requested.farmId(),requested.assignedMembershipId(),r.firstDate(),r.lastDate(),r.startTime(),r.durationMinutes(),r.daily(),requested.effectiveFrom());
        return round(requested.farmId(),requested.id());
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public ExecutionRound bumpRoundVersion(UUID farm,UUID id,long expectedVersion) {
        available(expectedVersion>=0 && expectedVersion<Long.MAX_VALUE,"Execution round version exhausted");
        available(jdbc.update("update work_execution_rounds set version=version+1,updated_at=now() where farm_id=? and id=? and version=?",farm,id,expectedVersion)==1,"Execution round version conflict");
        return round(farm,id);
    }

    public List<Slot> slotsOverlapping(UUID farm, UUID member, Window window) {
        return jdbc.query("""
                select * from work_time_slots where farm_id=? and assigned_membership_id=? and state='RESERVED'
                and starts_at<? and ends_at>? order by starts_at,id
                """, this::slot, farm, member, window.endsAt(), window.startsAt());
    }

    public Set<LocalDate> releasedOccurrences(UUID farm, UUID owner, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw new IllegalArgumentException("Invalid occurrence bounds");
        return new HashSet<>(jdbc.query("""
                select occurrence_at::date from work_time_slots where farm_id=? and (plan_id=? or round_id=?)
                and state='RELEASED' and occurrence_at>=? and occurrence_at<?
                """, (row, index) -> row.getObject(1, LocalDate.class), farm, owner, owner, from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan savePlan(Plan requested, long expectedVersion) {
        return savePlan(requested,expectedVersion,false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan savePlan(Plan requested,long expectedVersion,boolean preservePrior) {
        available(expectedVersion >= 0 && expectedVersion < Long.MAX_VALUE, "Work time plan version exhausted");
        var existing = planForSource(requested.farmId(), requested.source());
        available(existing.map(p -> p.id().equals(requested.id()) && p.version() == expectedVersion).orElse(expectedVersion == 0),
                "Work time plan version conflict");
        if(existing.isPresent()) {
            Plan old=existing.get();
            boolean hasHistory=Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from work_time_plan_history where farm_id=? and plan_id=?)",Boolean.class,requested.farmId(),requested.id()));
            available(!hasHistory || !requested.effectiveFrom().isBefore(old.effectiveFrom()),"Cannot rewrite prior approved timing coverage");
            Rule prior=preservePrior?priorRule(old,requested.effectiveFrom()):null;
            if(prior!=null)jdbc.update("""
                    insert into work_time_plan_history(id,farm_id,plan_id,assigned_membership_id,first_date,last_date,start_time,duration_minutes,daily,execution_round_id,version)
                    values (?,?,?,?,?,?,?,?,?,?,?)
                    """,UUID.randomUUID(),old.farmId(),old.id(),old.assignedMembershipId(),prior.firstDate(),prior.lastDate(),prior.startTime(),prior.durationMinutes(),prior.daily(),old.executionRoundId(),old.version());
        }
        Rule rule = requested.rule();
        Object first = rule == null ? null : rule.firstDate(), last = rule == null ? null : rule.lastDate();
        Object start = rule == null ? null : rule.startTime(), duration = rule == null ? null : rule.durationMinutes();
        Object daily = rule == null ? null : rule.daily();
        int changed;
        if (existing.isEmpty()) {
            changed = jdbc.update("insert into work_time_plans(id,farm_id," + sourceColumn(requested.source().type())
                    + ",assigned_membership_id,first_date,last_date,start_time,duration_minutes,daily,effective_from,version,execution_round_id,standalone_starts_at,standalone_ends_at)"
                    + " values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", requested.id(), requested.farmId(), requested.source().id(),
                    requested.assignedMembershipId(), first, last, start, duration, daily, requested.effectiveFrom(),
                    expectedVersion + 1, requested.executionRoundId(),
                    requested.standaloneWindow() == null ? null : requested.standaloneWindow().startsAt(),
                    requested.standaloneWindow() == null ? null : requested.standaloneWindow().endsAt());
        } else {
            changed = jdbc.update("""
                    update work_time_plans set assigned_membership_id=?,first_date=?,last_date=?,start_time=?,duration_minutes=?,daily=?,
                    effective_from=?,execution_round_id=?,standalone_starts_at=?,standalone_ends_at=?,version=version+1,updated_at=now() where farm_id=? and id=? and version=?
                    """, requested.assignedMembershipId(), first, last, start, duration, daily, requested.effectiveFrom(), requested.executionRoundId(),
                    requested.standaloneWindow() == null ? null : requested.standaloneWindow().startsAt(),
                    requested.standaloneWindow() == null ? null : requested.standaloneWindow().endsAt(),
                    requested.farmId(), requested.id(), expectedVersion);
        }
        available(changed == 1, "Work time plan version conflict");
        return planForSource(requested.farmId(), requested.source()).orElseThrow();
    }

    public Rule priorRule(Plan old,LocalDate replacementFrom) {
        if(old.rule()==null || !replacementFrom.isAfter(old.effectiveFrom()))return null;
        Rule rule=old.rule();LocalDate first=rule.firstDate().isBefore(old.effectiveFrom())?old.effectiveFrom():rule.firstDate();
        LocalDate last=replacementFrom.minusDays(1);
        if(rule.lastDate()!=null && rule.lastDate().isBefore(last))last=rule.lastDate();
        return last.isBefore(first)?null:new Rule(first,last,rule.startTime(),rule.durationMinutes(),rule.daily());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Slot reserveSlot(UUID farm, UUID planId, UUID roundId, UUID member, LocalDateTime occurrence, Window window) {
        if ((planId == null) == (roundId == null)) throw new IllegalArgumentException("A slot needs exactly one owner");
        var existing = jdbc.query("""
                select * from work_time_slots where farm_id=? and (plan_id=? or round_id=?) and occurrence_at=?
                """, this::slot, farm, planId, roundId, occurrence);
        if (!existing.isEmpty()) {
            Slot slot = existing.getFirst();
            if (slot.state() == SlotState.RELEASED) {
                throw new WorkTimeConflictException(Reason.REPLAN_REQUIRED, member, window, List.of());
            }
            available(Objects.equals(slot.assignedMembershipId(), member) && slot.window().equals(window),
                    "Work occurrence already has a different reservation");
            return slot;
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into work_time_slots(id,farm_id,plan_id,round_id,assigned_membership_id,occurrence_at,starts_at,ends_at,state)
                values (?,?,?,?,?,?,?,?,'RESERVED')
                """, id, farm, planId, roundId, member, occurrence, window.startsAt(), window.endsAt());
        return jdbc.query("select * from work_time_slots where farm_id=? and id=?", this::slot, farm, id).getFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseSlot(UUID farm, UUID slotId) {
        jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and id=? and state='RESERVED'", farm, slotId);
    }

    /** Explicit owner replanning, not materializer/reactual automatic reacquisition. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Slot reserveStandaloneSlot(Plan plan, Window window) {
        available(plan.source().type() == SourceType.STANDALONE, "Only standalone work uses this reservation command");
        available(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from work_tasks where farm_id=? and id=? and status in ('PLANNED','IN_PROGRESS'))",
                Boolean.class, plan.farmId(), plan.source().id())), "Terminal work timing is immutable");
        return reserveOwnedSlot(plan,window);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Slot reserveSourceSlot(Plan plan,Window window) {
        available(plan.source().type()!=SourceType.STANDALONE && plan.executionRoundId()==null && plan.assignedMembershipId()!=null,"Source requires an individual explicit reservation");
        return reserveOwnedSlot(plan,window);
    }

    private Slot reserveOwnedSlot(Plan plan,Window window) {
        var existing = jdbc.query("select * from work_time_slots where farm_id=? and plan_id=? and occurrence_at=?",
                this::slot, plan.farmId(), plan.id(), window.startsAt());
        if (existing.isEmpty()) return reserveSlot(plan.farmId(), plan.id(), null, plan.assignedMembershipId(), window.startsAt(), window);
        Slot old = existing.getFirst();
        jdbc.update("update work_time_slots set assigned_membership_id=?,starts_at=?,ends_at=?,state='RESERVED',released_at=null where farm_id=? and id=?",
                plan.assignedMembershipId(), window.startsAt(), window.endsAt(), plan.farmId(), old.id());
        return jdbc.query("select * from work_time_slots where farm_id=? and id=?", this::slot, plan.farmId(), old.id()).getFirst();
    }

    private String sourceColumn(SourceType type) {
        return switch (type) {
            case STANDALONE -> "work_task_id";
            case FEEDING -> "feeding_schedule_id";
            case CARE -> "care_schedule_id";
            case VACCINATION -> "vaccination_schedule_id";
        };
    }
    private Plan plan(ResultSet row, int index) throws SQLException {
        SourceRef source = null;
        for (SourceType type : SourceType.values()) {
            UUID id = row.getObject(sourceColumn(type), UUID.class);
            if (id != null) source = new SourceRef(type, id);
        }
        Rule rule = row.getObject("first_date") == null ? null : new Rule(row.getObject("first_date", LocalDate.class),
                row.getObject("last_date", LocalDate.class), row.getObject("start_time", LocalTime.class),
                row.getInt("duration_minutes"), row.getBoolean("daily"));
        return new Plan(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class), source,
                row.getObject("assigned_membership_id", UUID.class), rule, row.getObject("effective_from", LocalDate.class),
                row.getLong("version"), row.getObject("execution_round_id", UUID.class),
                row.getObject("standalone_starts_at") == null ? null : new Window(row.getObject("standalone_starts_at", LocalDateTime.class),
                        row.getObject("standalone_ends_at", LocalDateTime.class)));
    }
    private Slot slot(ResultSet row, int index) throws SQLException {
        return new Slot(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class), row.getObject("plan_id", UUID.class),
                row.getObject("round_id", UUID.class), row.getObject("assigned_membership_id", UUID.class), row.getObject("occurrence_at", LocalDateTime.class),
                new Window(row.getObject("starts_at", LocalDateTime.class), row.getObject("ends_at", LocalDateTime.class)),
                SlotState.valueOf(row.getString("state")), row.getTimestamp("created_at").toInstant());
    }
}
