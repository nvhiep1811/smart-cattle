package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.paging.PageResponse;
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
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.AssigneeOption;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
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

    // Called inside the service's existing farm-locked transaction; no policy or locking here.

    public Boolean feedingOccurrenceCompleted(UUID farm,UUID source,LocalDateTime at) {
        return jdbc.queryForObject("""
                    select exists(select 1 from feeding_schedules s where s.farm_id=? and s.id=? and
                        (s.status='CANCELLED' or exists(select 1 from daily_feed_logs l where l.farm_id=s.farm_id
                          and l.schedule_id=s.id and l.occurrence_at=? and l.status='ACTIVE')))
                    """,Boolean.class,farm,source,at);
    }

    public Boolean slotReleased(UUID farm,UUID slot) {
        return jdbc.queryForObject("select exists(select 1 from work_time_slots where farm_id=? and id=? and state='RELEASED')",Boolean.class,farm,slot);
    }

    public List<SharedFeedingSlot> sharedFeedingSlots(UUID farm,UUID source) {
        return jdbc.query("""
                select s.id,s.round_id,s.occurrence_at from work_time_slots s
                where s.farm_id=? and s.state='RESERVED' and s.round_id is not null
                  and exists(select 1 from work_time_plans p where p.farm_id=s.farm_id and p.feeding_schedule_id=?
                    and (p.execution_round_id=s.round_id or exists(select 1 from work_time_plan_history h
                      where h.farm_id=p.farm_id and h.plan_id=p.id and h.execution_round_id=s.round_id
                        and h.first_date<=s.occurrence_at::date and h.last_date>=s.occurrence_at::date)))
                order by s.occurrence_at,s.id limit 10001
                """,(row,index)->new SharedFeedingSlot(row.getObject("id",UUID.class),row.getObject("round_id",UUID.class),
                        row.getTimestamp("occurrence_at").toLocalDateTime()),farm,source);
    }

    public List<UUID> terminalTaskIdsForSlot(UUID farm,UUID slot) {
        return jdbc.query("select id from work_tasks where farm_id=? and time_slot_id=? and timing_state='RESERVED' and status in ('COMPLETED','CANCELLED')",
                (row,index)->row.getObject(1,UUID.class),farm,slot);
    }

    public List<UUID> plannedFeedingTaskIdsFrom(UUID farm,UUID source,LocalDate from) {
        return jdbc.query("select id from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at::date>=? and status='PLANNED' order by scheduled_at,id limit 10001",
                    (row,index)->row.getObject(1,UUID.class),farm,source,from);
    }

    public List<String> feedingTaskStates(UUID farm,UUID source,LocalDateTime at) {
        return jdbc.queryForList("select status from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",String.class,farm,source,at);
    }

    public List<UUID> releaseRoundSlotsFrom(UUID farm,UUID round,LocalDate from) {
        return jdbc.queryForList("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and round_id=? and state='RESERVED' and occurrence_at::date>=? returning id",UUID.class,farm,round,from);
    }

    public Boolean performedFeedingOccurrencesFrom(UUID farm,UUID source,LocalDate from) {
        return jdbc.queryForObject("""
                select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at::date>=?)
                    or exists(select 1 from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at::date>=? and status in ('IN_PROGRESS','COMPLETED'))
                """,Boolean.class,farm,source,from,farm,source,from);
    }

    public void releasePlanSlotsFrom(UUID farm,UUID plan,LocalDate from) {
        jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and plan_id=? and state='RESERVED' and occurrence_at::date>=?",farm,plan,from);
    }

    public List<UUID> pendingSourceTaskIdsFrom(UUID farm,SourceRef source,LocalDate effective) {
        return jdbc.query("select id from work_tasks where farm_id=? and "+(source.type()==SourceType.STANDALONE?"id":sourceColumn(source.type()))+"=? and scheduled_at::date>=? and status in ('PLANNED','IN_PROGRESS') order by scheduled_at,id limit 10001",
                (row,index)->row.getObject(1,UUID.class),farm,source.id(),effective);
    }

    public void releasePlanSlots(UUID farm,UUID plan) {
        jdbc.update("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and plan_id=? and state='RESERVED'",farm,plan);
    }

    public Boolean releasedOccurrence(UUID farm,UUID owner,LocalDate day,Window window) {
        return jdbc.queryForObject("""
                select exists(select 1 from work_time_slots where farm_id=? and (plan_id=? or round_id=?)
                and state='RELEASED' and occurrence_at::date=? and starts_at=? and ends_at=?)
                """, Boolean.class, farm, owner, owner, day, window.startsAt(), window.endsAt());
    }

    public List<SourceRef> missingActiveSources(UUID farm,UUID member,LocalDate first,LocalDate last) {
        return jdbc.query("""
                select type,id from (
                  select 'STANDALONE' as type,t.id,t.scheduled_at::date as first_day,t.scheduled_at::date as last_day
                  from work_tasks t left join work_time_plans p on p.farm_id=t.farm_id and p.work_task_id=t.id
                  where t.farm_id=? and t.assigned_membership_id=? and t.source_type='STANDALONE' and t.status in ('PLANNED','IN_PROGRESS')
                  and (p.id is null or (p.first_date is null and p.standalone_starts_at is null))
                  -- Work handed in (a worker's own readings, a report) waits for review only: its time is behind it.
                  and not exists (select 1 from work_task_specs s where s.farm_id=t.farm_id and s.work_task_id=t.id
                                  and s.review_state in ('SUBMITTED','ACCEPTED'))
                  -- A worker's own report of work done holds no time either, handed in yet or not (a by-cow type waits for its cows).
                  and not exists (select 1 from work_task_review_events e where e.farm_id=t.farm_id and e.work_task_id=t.id
                                  and e.event='SELF_REPORT')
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
    }

    public List<SourceRef> replanRequiredSources(UUID farm,UUID member,LocalDate first,LocalDate last) {
        return jdbc.query("""
                select source_type,coalesce(feeding_schedule_id,care_schedule_id,vaccination_schedule_id,id) source_id from work_tasks
                where farm_id=? and assigned_membership_id=? and status in ('PLANNED','IN_PROGRESS') and timing_state='REPLAN_REQUIRED'
                  and coalesce(planned_ends_at,scheduled_at)::date>=?::date-1
                  and (?::date is null or coalesce(planned_starts_at,scheduled_at)::date<=?::date+1)
                """,(row,index)->new SourceRef(SourceType.valueOf(row.getString(1)),row.getObject(2,UUID.class)),farm,member,first,last,last);
    }

    public record AvailabilityMember(UUID id,String name) { }

    private record MemberSource(UUID member,SourceRef source) { }

    /** Same diagnostics/date padding as the command preflight, grouped by the bounded employee page. */
    public Map<UUID,List<SourceRef>> missingActiveSourcesForMembers(UUID farm,List<UUID> members,LocalDate first,LocalDate last) {
        if(members.isEmpty())return Map.of();
        String ids=memberPlaceholders(members);
        var args=new ArrayList<Object>();
        for(int i=0;i<4;i++){args.add(farm);args.addAll(members);}
        args.add(first);args.add(last);args.add(last);
        var rows=jdbc.query("""
                select member_id,type,id from (
                  select t.assigned_membership_id member_id,'STANDALONE' as type,t.id,t.scheduled_at::date as first_day,t.scheduled_at::date as last_day
                  from work_tasks t left join work_time_plans p on p.farm_id=t.farm_id and p.work_task_id=t.id
                  where t.farm_id=? and t.assigned_membership_id in (%s) and t.source_type='STANDALONE' and t.status in ('PLANNED','IN_PROGRESS')
                  and (p.id is null or (p.first_date is null and p.standalone_starts_at is null))
                  -- Work handed in (a worker's own readings, a report) waits for review only: its time is behind it.
                  and not exists (select 1 from work_task_specs s where s.farm_id=t.farm_id and s.work_task_id=t.id
                                  and s.review_state in ('SUBMITTED','ACCEPTED'))
                  -- A worker's own report of work done holds no time either, handed in yet or not (a by-cow type waits for its cows).
                  and not exists (select 1 from work_task_review_events e where e.farm_id=t.farm_id and e.work_task_id=t.id
                                  and e.event='SELF_REPORT')
                  union all
                  select f.assigned_membership_id,'FEEDING',f.id,f.start_date,case when p.first_date is not null then least(coalesce(f.end_date,p.effective_from-1),p.effective_from-1)
                    when f.frequency='DAILY' then f.end_date else f.start_date end
                  from feeding_schedules f left join work_time_plans p on p.farm_id=f.farm_id and p.feeding_schedule_id=f.id
                  where f.farm_id=? and f.assigned_membership_id in (%s) and f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')
                  and (p.id is null or p.first_date is null or p.effective_from>f.start_date)
                  union all
                  select c.assigned_membership_id,'CARE',c.id,c.scheduled_at::date,c.scheduled_at::date
                  from care_schedules c left join work_time_plans p on p.farm_id=c.farm_id and p.care_schedule_id=c.id
                  where c.farm_id=? and c.assigned_membership_id in (%s) and c.status in ('PLANNED','IN_PROGRESS') and (p.id is null or p.first_date is null)
                  union all
                  select v.assigned_membership_id,'VACCINATION',v.id,v.scheduled_date,v.scheduled_date
                  from vaccination_schedules v left join work_time_plans p on p.farm_id=v.farm_id and p.vaccination_schedule_id=v.id
                  where v.farm_id=? and v.assigned_membership_id in (%s) and v.status in ('PLANNED','IN_PROGRESS') and (p.id is null or p.first_date is null)
                ) missing where (last_day is null or last_day>=?::date-1) and (?::date is null or first_day<=?::date+1)
                order by member_id,type,id
                """.formatted(ids,ids,ids,ids),(row,index)->new MemberSource(row.getObject("member_id",UUID.class),
                        new SourceRef(SourceType.valueOf(row.getString("type")),row.getObject("id",UUID.class))),args.toArray());
        return memberSources(rows);
    }

    public Map<UUID,List<SourceRef>> replanRequiredSourcesForMembers(UUID farm,List<UUID> members,LocalDate first,LocalDate last) {
        if(members.isEmpty())return Map.of();
        var args=new ArrayList<Object>();args.add(farm);args.addAll(members);args.add(first);args.add(last);args.add(last);
        return memberSources(jdbc.query("""
                select assigned_membership_id,source_type,coalesce(feeding_schedule_id,care_schedule_id,vaccination_schedule_id,id) source_id
                from work_tasks where farm_id=? and assigned_membership_id in (%s)
                  and status in ('PLANNED','IN_PROGRESS') and timing_state='REPLAN_REQUIRED'
                  and coalesce(planned_ends_at,scheduled_at)::date>=?::date-1
                  and (?::date is null or coalesce(planned_starts_at,scheduled_at)::date<=?::date+1)
                """.formatted(memberPlaceholders(members)),(row,index)->new MemberSource(row.getObject("assigned_membership_id",UUID.class),
                        new SourceRef(SourceType.valueOf(row.getString("source_type")),row.getObject("source_id",UUID.class))),args.toArray()));
    }

    private Map<UUID,List<SourceRef>> memberSources(List<MemberSource> rows) {
        return rows.stream().collect(Collectors.groupingBy(MemberSource::member,LinkedHashMap::new,
                Collectors.mapping(MemberSource::source,Collectors.toList())));
    }

    private String memberPlaceholders(List<UUID> members) {
        if(members.size()>100 || members.stream().anyMatch(Objects::isNull) || new HashSet<>(members).size()!=members.size())
            throw new IllegalArgumentException("Availability requires at most 100 distinct employee IDs");
        return String.join(",",Collections.nCopies(members.size(),"?"));
    }

    private String requestedMembers(List<UUID> members) {
        memberPlaceholders(members);
        return "with requested_members(id) as (values "+String.join(",",Collections.nCopies(members.size(),"(?::uuid)"))+") ";
    }

    private <T> Map<UUID,List<T>> boundedMemberRows(List<T> rows,Function<T,UUID> memberId) {
        Map<UUID,List<T>> grouped=new LinkedHashMap<>();
        for(T row:rows) {
            UUID member=memberId.apply(row);
            var values=grouped.computeIfAbsent(member,key->new ArrayList<>());
            values.add(row);
            if(values.size()>10000)throw new WorkTimeConflictException(Reason.UNVERIFIED,member,null,List.of());
        }
        return grouped;
    }

    /** LATERAL applies the SQL sentinel limit to EACH employee, not to the whole page. */
    public Map<UUID,List<Slot>> slotsForMembersPeriod(UUID farm,List<UUID> members,LocalDateTime from,LocalDateTime until) {
        if(members.isEmpty())return Map.of();
        var args=new ArrayList<Object>(members);args.add(farm);args.add(until);args.add(from);
        var rows=jdbc.query(requestedMembers(members)+"""
                select s.* from requested_members m cross join lateral (
                    select * from work_time_slots where farm_id=? and assigned_membership_id=m.id
                    and starts_at<? and ends_at>? order by starts_at,id limit 10001
                ) s
                """,this::slot,args.toArray());
        return boundedMemberRows(rows,Slot::assignedMembershipId);
    }

    public Map<UUID,List<Plan>> activePlansForMembers(UUID farm,List<UUID> members,LocalDate first,LocalDate last) {
        if(members.isEmpty())return Map.of();
        Objects.requireNonNull(first);Objects.requireNonNull(last);
        var args=new ArrayList<Object>(members);args.add(farm);args.add(last);args.add(first.minusDays(1));
        String activeJoins="""
                left join work_tasks t on t.farm_id=p.farm_id and t.id=p.work_task_id
                left join feeding_schedules f on f.farm_id=p.farm_id and f.id=p.feeding_schedule_id
                left join care_schedules c on c.farm_id=p.farm_id and c.id=p.care_schedule_id
                left join vaccination_schedules v on v.farm_id=p.farm_id and v.id=p.vaccination_schedule_id
                """;
        String active="""
                and (t.status in ('PLANNED','IN_PROGRESS') or
                    (f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')) or
                    c.status in ('PLANNED','IN_PROGRESS') or v.status in ('PLANNED','IN_PROGRESS'))
                """;
        var rows=new ArrayList<>(jdbc.query(requestedMembers(members)+"select p.* from requested_members m cross join lateral (select p.* from work_time_plans p "
                +activeJoins+" where p.farm_id=? and p.assigned_membership_id=m.id "+active+"""
                and coalesce(p.standalone_starts_at::date,p.effective_from)<=?
                and (coalesce(p.standalone_ends_at::date,p.last_date) is null or coalesce(p.standalone_ends_at::date,p.last_date)>=?)
                order by p.id limit 10001) p
                """,this::plan,args.toArray()));
        rows.addAll(jdbc.query(requestedMembers(members)+"""
                select p.* from requested_members m cross join lateral (
                select p.*,h.first_date prior_first,h.last_date prior_last,h.start_time prior_time,
                       h.duration_minutes prior_duration,h.daily prior_daily,h.assigned_membership_id prior_member,
                       h.execution_round_id prior_round,h.version prior_version
                from work_time_plan_history h join work_time_plans p on p.farm_id=h.farm_id and p.id=h.plan_id
                """+activeJoins+" where h.farm_id=? and h.assigned_membership_id=m.id "+active+"""
                and h.first_date<=? and h.last_date>=? order by h.first_date,h.id limit 10001) p
                """,(row,index)->{
                    Plan current=plan(row,index);
                    Rule prior=new Rule(row.getObject("prior_first",LocalDate.class),row.getObject("prior_last",LocalDate.class),
                            row.getObject("prior_time",LocalTime.class),row.getInt("prior_duration"),row.getBoolean("prior_daily"));
                    return new Plan(current.id(),farm,current.source(),row.getObject("prior_member",UUID.class),prior,prior.firstDate(),
                            row.getLong("prior_version"),row.getObject("prior_round",UUID.class));
                },args.toArray()));
        return boundedMemberRows(rows,Plan::assignedMembershipId);
    }

    private record PriorCoverage(SourceRef source,LocalDate sourceFirst,LocalDate effectiveFrom,boolean planned,
                                 LocalDate first,LocalDate last) { }

    /** Resolve all potentially missing feeding histories in ONE query, independent of source count. */
    public Set<SourceRef> priorCoverageKnownForMembers(UUID farm,List<UUID> members,LocalDate first,LocalDate last) {
        if(members.isEmpty())return Set.of();
        var args=new ArrayList<Object>();args.add(first);args.add(last);args.add(farm);args.addAll(members);
        var rows=jdbc.query("""
                select f.id source_id,f.start_date source_first,p.effective_from,p.first_date,
                       h.first_date prior_first,h.last_date prior_last
                from feeding_schedules f left join work_time_plans p on p.farm_id=f.farm_id and p.feeding_schedule_id=f.id
                left join work_time_plan_history h on h.farm_id=p.farm_id and h.plan_id=p.id
                  and h.last_date>=greatest(?::date-1,f.start_date)
                  and h.first_date<=least(p.effective_from-1,?::date+1)
                where f.farm_id=? and f.assigned_membership_id in (%s)
                  and f.status<>'CANCELLED' and (f.frequency='DAILY' or f.status<>'COMPLETED')
                  and (p.id is null or p.first_date is null or p.effective_from>f.start_date)
                order by f.id,h.first_date,h.last_date
                """.formatted(memberPlaceholders(members)),(row,index)->new PriorCoverage(
                        new SourceRef(SourceType.FEEDING,row.getObject("source_id",UUID.class)),row.getObject("source_first",LocalDate.class),
                        row.getObject("effective_from",LocalDate.class),row.getObject("first_date")!=null,
                        row.getObject("prior_first",LocalDate.class),row.getObject("prior_last",LocalDate.class)),args.toArray());
        var grouped=rows.stream().collect(Collectors.groupingBy(PriorCoverage::source,LinkedHashMap::new,Collectors.toList()));
        Set<SourceRef> known=new HashSet<>();
        for(var entry:grouped.entrySet()) {
            var coverage=entry.getValue().getFirst();
            if(!coverage.planned())continue;
            LocalDate cursor=first.minusDays(1).isAfter(coverage.sourceFirst())?first.minusDays(1):coverage.sourceFirst();
            LocalDate until=coverage.effectiveFrom().minusDays(1);
            if(last!=null && last.plusDays(1).isBefore(until))until=last.plusDays(1);
            if(cursor.isAfter(until)){known.add(entry.getKey());continue;}
            for(var range:entry.getValue()) {
                if(range.first()==null || range.first().isAfter(cursor))break;
                if(!range.last().isBefore(until)){known.add(entry.getKey());break;}
                if(!range.last().isBefore(cursor))cursor=range.last().plusDays(1);
            }
        }
        return known;
    }

    public PageResponse<AvailabilityMember> availabilityMembers(UUID farm,UUID membershipId,int page,int size) {
        String filter=membershipId==null?"":" and m.id=?";
        var args=new ArrayList<Object>(List.of(farm));if(membershipId!=null)args.add(membershipId);
        String members=" from farm_memberships m join users u on u.id=m.user_id and u.enabled=true where m.farm_id=? and m.status='ACTIVE'"+filter;
        long total=jdbc.queryForObject("select count(*)"+members,Long.class,args.toArray());
        if(membershipId!=null && total==0)throw new OperationsNotFoundException();
        args.add(size);args.add((long)page*size);
        var rows=jdbc.query("select m.id,coalesce(m.farm_display_name,u.display_name,u.username) full_name"+members+" order by m.id limit ? offset ?",
                (row,index)->new AvailabilityMember(row.getObject("id",UUID.class),row.getString("full_name")),args.toArray());
        return PageResponse.of(List.copyOf(rows),page,size,total);
    }

    PageResponse<AssigneeOption> assigneeOptions(UUID farm, String search, int limit) {
        // Some legacy account display names are initialized from the login identifier.
        String from = """
                FROM (
                    SELECT m.id, coalesce(m.farm_display_name, CASE
                        WHEN lower(btrim(u.display_name)) NOT IN (lower(u.username),lower(u.email))
                        THEN nullif(btrim(u.display_name),'') END) AS display_name
                    FROM farm_memberships m JOIN users u ON u.id=m.user_id
                    WHERE m.farm_id=? AND m.status='ACTIVE' AND u.enabled
                ) members WHERE strpos(lower(coalesce(display_name,'')),lower(?))>0
                """;
        long total = jdbc.queryForObject("SELECT count(*) " + from, Long.class, farm, search);
        var rows = jdbc.query("SELECT id,display_name " + from + " ORDER BY lower(display_name) NULLS LAST,id LIMIT ?",
                (row, n) -> new AssigneeOption(row.getObject("id", UUID.class), row.getString("display_name")),
                farm, search, limit);
        return PageResponse.of(rows, 0, limit, total);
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
