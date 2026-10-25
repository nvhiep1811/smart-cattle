package com.smartcattle.core_service.domain.operations.work;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.*;
import java.util.*;

@Repository @RequiredArgsConstructor
public class MaterializeRepository {
    private static final int SCHEDULER_PAGE_SIZE = 500;
    private final JdbcTemplate jdbc;
    private final OperationsClock clock;
    private final WorkTimeRepository times;
    public record Source(UUID id,boolean feed,LocalDate first,LocalDate last,LocalTime time,UUID assignee) {}

    public List<UUID> activeFarmIds() {
        return jdbc.queryForList("SELECT id FROM farms WHERE status = 'ACTIVE'", UUID.class);
    }
    public List<String> farmStatusesForUpdate(UUID farmId) {
        return jdbc.query("SELECT status FROM farms WHERE id=? FOR UPDATE",
                (rs, rowNum) -> rs.getString("status"), farmId);
    }
    public UUID activeOwner(UUID farmId) {
        return jdbc.query("SELECT user_id FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE' LIMIT 1",
                (rs, rowNum) -> rs.getObject("user_id", UUID.class), farmId).stream().findFirst().orElse(null);
    }

    /** At most 1001 rows: the extra row is an overflow sentinel, before expanding dates. */
    public List<Source> sources(UUID farm,UUID worker,LocalDate from,LocalDate to) {
        return querySources(farm,worker,from,to,null,false);
    }

    /** Reads every eligible source across stable, bounded pages while the caller holds the farm lock. */
    public List<Source> schedulerSourcesPage(UUID farm,LocalDate from,LocalDate to,Source after) {
        return querySources(farm,null,from,to,after,true);
    }

    private List<Source> querySources(UUID farm,UUID worker,LocalDate from,LocalDate to,Source after,boolean scheduler) {
        String memberFilter=worker==null?"":" and m.id=?";
        String currentEligibility="exists (select 1 from farm_memberships m join users u on u.id=m.user_id and u.enabled=true where m.farm_id=s.farm_id and m.id=s.assigned_membership_id and m.status='ACTIVE'"+memberFilter+")";
        String historyEligibility="exists (select 1 from work_time_plans p join work_time_plan_history h on h.farm_id=p.farm_id and h.plan_id=p.id join farm_memberships m on m.farm_id=h.farm_id and m.id=h.assigned_membership_id and m.status='ACTIVE' join users u on u.id=m.user_id and u.enabled=true where p.farm_id=s.farm_id and p.%s=s.id and h.first_date<=? and h.last_date>=?"+memberFilter+")";
        String sql="""
                select * from (
                  select s.id,true feed,greatest(s.start_date,?) first,least(coalesce(s.end_date,?),?) last,
                         s.scheduled_time at,s.assigned_membership_id assignee
                  from feeding_schedules s
                """+" where s.farm_id=? and s.status<>'CANCELLED' and s.start_date<=? and (s.end_date is null or s.end_date>=?) and ("+currentEligibility+" or "+historyEligibility.formatted("feeding_schedule_id")+")"+
                " union all select s.id,false,s.scheduled_at::date,s.scheduled_at::date,s.scheduled_at::time,s.assigned_membership_id from care_schedules s"+
                " where s.farm_id=? and s.status<>'CANCELLED' and s.scheduled_at>=? and s.scheduled_at<? and ("+currentEligibility+" or "+historyEligibility.formatted("care_schedule_id")+")"+
                ") candidates";
        var args=new ArrayList<Object>(List.of(from,to,to,farm,to,from));if(worker!=null)args.add(worker);
        args.addAll(List.of(to,from));if(worker!=null)args.add(worker);
        args.addAll(List.of(farm,from.atStartOfDay(),to.plusDays(1).atStartOfDay()));if(worker!=null)args.add(worker);
        args.addAll(List.of(to,from));if(worker!=null)args.add(worker);
        if(scheduler) {
            if(after!=null) {
                sql+=" where (feed,id) > (?,?)";
                args.add(after.feed());args.add(after.id());
            }
            sql+=" order by feed,id limit ?";
            args.add(SCHEDULER_PAGE_SIZE);
        } else sql+=" limit 1001";
        return jdbc.query(sql,(r,n)->new Source(r.getObject("id",UUID.class),r.getBoolean("feed"),r.getObject("first",LocalDate.class),
                r.getObject("last",LocalDate.class),r.getObject("at",LocalTime.class),r.getObject("assignee",UUID.class)),args.toArray());
    }

    /** Scope is resolved again per date: one request may cross an assignment change. */
    public UUID eligibleAssignee(UUID farm,Source source,LocalDate date) {
        var plan=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(source.feed()?WorkTaskDtos.SourceType.FEEDING:WorkTaskDtos.SourceType.CARE,source.id()),date);
        UUID member=plan.isPresent()?plan.get().assignedMembershipId():source.assignee();
        if(member==null)return null;
        return jdbc.query("select m.id from farm_memberships m join users u on u.id=m.user_id and u.enabled=true where m.farm_id=? and m.id=? and m.status='ACTIVE'",(row,index)->row.getObject(1,UUID.class),farm,member).stream().findFirst().orElse(null);
    }

    /** Existing PLANNED, COMPLETED and CANCELLED rows are all immutable to this command. */
    public UUID insertMissing(UUID farm,Source source,LocalDateTime at,UUID actor) {
        var plan=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(source.feed()?WorkTaskDtos.SourceType.FEEDING:WorkTaskDtos.SourceType.CARE,source.id()),at.toLocalDate());
        UUID assignee=eligibleAssignee(farm,source,at.toLocalDate());
        if(plan.isPresent())at=plan.get().rule().occurrence(at.toLocalDate()).startsAt();
        if(assignee==null)return null;
        String column=source.feed()?"feeding_schedule_id":"care_schedule_id";
        String actual=source.feed()?
                "select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at=? and status='ACTIVE'":
                "select 1 from care_records where farm_id=? and schedule_id=? and record_status='ACTIVE'";
        String sql="with actual as (select exists("+actual+") done) "+
                "insert into work_tasks(id,farm_id,"+column+",scheduled_at,assigned_membership_id,status,created_by,progress_percent,completed_at) "+
                "select ?,?,?,?,?,case when done then 'COMPLETED' else 'PLANNED' end,?,case when done then 100 else 0 end,case when done then cast(? as timestamp) else null end from actual "+
                "on conflict(farm_id,"+column+",scheduled_at) do nothing returning id";
        var args=new ArrayList<Object>(List.of(farm,source.id()));
        if(source.feed())args.add(at);
        args.addAll(List.of(UUID.randomUUID(),farm,source.id(),at,assignee,actor,clock.now()));
        return jdbc.query(sql,(r,n)->r.getObject(1,UUID.class),args.toArray()).stream().findFirst().orElse(null);
    }
    public UUID existingTask(UUID farm,Source source,LocalDateTime at) {
        var plan=times.planForOccurrence(farm,new WorkTimeDtos.SourceRef(source.feed()?WorkTaskDtos.SourceType.FEEDING:WorkTaskDtos.SourceType.CARE,source.id()),at.toLocalDate());
        if(plan.isPresent())at=plan.get().rule().occurrence(at.toLocalDate()).startsAt();
        return jdbc.query("select id from work_tasks where farm_id=? and "+(source.feed()?"feeding_schedule_id":"care_schedule_id")+"=? and scheduled_at=?",(row,index)->row.getObject(1,UUID.class),farm,source.id(),at).stream().findFirst().orElse(null);
    }

    public void auditCommand(UUID farm,UUID actor,int schedules,int occurrences,int created) {
        jdbc.update("""
                insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                values (?,?,?,'MATERIALIZE','WORK_MATERIALIZATION',?,?)
                """,UUID.randomUUID(),farm,actor,UUID.randomUUID(),"schedules="+schedules+", occurrences="+occurrences+", created="+created);
    }
}
