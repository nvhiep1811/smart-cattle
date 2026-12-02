package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationDtos.Confirmation;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.fcr.FcrPolicy.*;

@Repository
public class FcrRepository {
    private final JdbcTemplate jdbc;
    /** Business "now": an open feed task is late once its due time (else its start) has passed. */
    private final OperationsClock clock;

    @Autowired
    public FcrRepository(JdbcTemplate jdbc,OperationsClock clock) {
        this.jdbc=jdbc;
        this.clock=clock;
    }

    /** For SQL contract tests: the business zone's system clock. */
    public FcrRepository(JdbcTemplate jdbc) {
        this(jdbc,new OperationsClock("Asia/Ho_Chi_Minh"));
    }

    public void requireBatch(UUID farm,UUID batch) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from production_batches where farm_id=? and id=?)",Boolean.class,farm,batch)))
            throw new OperationsNotFoundException();
    }

    public void createConfirmation(UUID farm,UUID batch,UUID created,LocalDateTime from,LocalDateTime to,UUID actor) {
        jdbc.update("insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,0) on conflict do nothing",farm,batch);
        jdbc.update("""
                    insert into feed_completeness_confirmations(id,farm_id,production_batch_id,period_from,period_to,source_revision,confirmed_by)
                    select ?,farm_id,production_batch_id,?,?,revision,? from batch_feed_revisions where farm_id=? and production_batch_id=?
                    """,created,from,to,actor,farm,batch);
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,'CONFIRM','FEED_CONFIRMATION',?,?)",
                    UUID.randomUUID(),farm,actor,created,"Owner attested feed completeness for ["+from+","+to+")");
    }

    public Confirmation confirmation(UUID farm,UUID batch,UUID id) {
        return jdbc.query("select * from feed_completeness_confirmations where farm_id=? and production_batch_id=? and id=?",(r,n)->{
            var invalidated=r.getTimestamp("invalidated_at");
            return new Confirmation(r.getObject("id",UUID.class),batch,r.getTimestamp("period_from").toLocalDateTime(),
                    r.getTimestamp("period_to").toLocalDateTime(),r.getLong("source_revision"),r.getObject("confirmed_by",UUID.class),
                    r.getTimestamp("confirmed_at").toInstant(),invalidated==null,invalidated==null?null:invalidated.toInstant());
        },farm,batch,id).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    public void invalidateConfirmations(UUID farm,UUID batch,LocalDateTime fedAt) {
        jdbc.update("""
                insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,1)
                on conflict(farm_id,production_batch_id) do update set revision=batch_feed_revisions.revision+1
                """,farm,batch);
        jdbc.update("""
                update feed_completeness_confirmations set invalidated_at=now()
                where farm_id=? and production_batch_id=? and invalidated_at is null and period_from<=? and period_to>?
                """,farm,batch,fedAt,fedAt);
    }

    public Evidence evidence(UUID farm,UUID batch,LocalDateTime from,LocalDateTime to) {
        var known=jdbc.query("""
                select b.created_at>=c.recorded_at or ? >= c.effective_from
                from production_batches b cross join batch_history_cutover c where b.farm_id=? and b.id=?
                """,(r,n)->r.getBoolean(1),from,farm,batch);
        if(known.isEmpty())throw new OperationsNotFoundException();
        // Every animal in the lot at some point of [from,to): in-weight on the day it is counted from (the period
        // start, or the day it joined), out-weight on the day it is counted to (the period end, or the day it was moved
        // out), its sale weight, or its last weighing before it died or was culled. A weighing counts for its business
        // day: farms weigh a lot in rounds through the day, never at 00:00.
        var spans=jdbc.query("""
                with spans as (
                  select cattle_id,count(*) intervals,min(effective_from) joined_at,
                         case when bool_or(effective_to is null) then null else max(effective_to) end left_at
                  from cattle_batch_memberships
                  where farm_id=? and production_batch_id=? and effective_from<? and (effective_to is null or effective_to>?)
                  group by cattle_id
                ), base as (
                  select s.cattle_id,s.intervals,s.left_at,greatest(s.joined_at,?::timestamp) in_at,c.farm_id,c.status,
                         c.deleted_at is not null deleted,st.sold_at,si.actual_weight_kg sale_kg,x.exited_at
                  from spans s
                  join cattle c on c.farm_id=? and c.id=s.cattle_id
                  left join cattle_sale_items si on si.farm_id=c.farm_id and si.cattle_id=c.id
                  left join sale_transactions st on st.farm_id=si.farm_id and st.id=si.sale_transaction_id
                  left join cattle_exit_records x on x.farm_id=c.farm_id and x.cattle_id=c.id
                )
                select b.cattle_id,b.intervals,b.left_at,b.in_at,b.status,b.deleted,b.sold_at,b.sale_kg,b.exited_at,
                       coalesce(wi.weight_kg,ik.initial_weight_kg) in_kg,wt.weight_kg end_kg,wm.weight_kg moved_kg,wx.weight_kg exit_kg
                from base b
                left join lateral (select g.weight_kg from growth_records g where g.farm_id=b.farm_id and g.cattle_id=b.cattle_id
                    and g.measured_at>=b.in_at::date and g.measured_at<b.in_at::date+1 order by g.measured_at limit 1) wi on true
                left join lateral (select i.initial_weight_kg from cattle_intake_records i where i.farm_id=b.farm_id
                    and i.cattle_id=b.cattle_id and i.entry_date=b.in_at::date limit 1) ik on true
                left join lateral (select g.weight_kg from growth_records g where g.farm_id=b.farm_id and g.cattle_id=b.cattle_id
                    and g.measured_at>=?::timestamp::date and g.measured_at<?::timestamp::date+1 order by g.measured_at limit 1) wt on true
                left join lateral (select g.weight_kg from growth_records g where g.farm_id=b.farm_id and g.cattle_id=b.cattle_id
                    and b.left_at is not null and g.measured_at>=b.left_at::date and g.measured_at<b.left_at::date+1
                    order by g.measured_at desc limit 1) wm on true
                left join lateral (select g.weight_kg from growth_records g where g.farm_id=b.farm_id and g.cattle_id=b.cattle_id
                    and b.exited_at is not null and g.measured_at>=b.in_at::date and g.measured_at<=b.exited_at
                    order by g.measured_at desc limit 1) wx on true
                order by b.cattle_id
                """,(r,n)->new Span(r.getObject("cattle_id",UUID.class),r.getInt("intervals"),
                        r.getObject("left_at",LocalDateTime.class),r.getObject("in_at",LocalDateTime.class),
                        r.getString("status"),r.getBoolean("deleted"),r.getObject("sold_at",LocalDateTime.class),
                        r.getBigDecimal("sale_kg"),r.getObject("exited_at",LocalDateTime.class),r.getBigDecimal("in_kg"),
                        r.getBigDecimal("end_kg"),r.getBigDecimal("moved_kg"),r.getBigDecimal("exit_kg")),
                farm,batch,to,from,from,farm,to,to);
        boolean changed=false;
        var weights=new ArrayList<WeightBoundary>();
        for(var s:spans) {
            // Gone before the period (an older row left open): not part of it.
            if((s.soldAt()!=null&&s.soldAt().isBefore(from))||(s.exitedAt()!=null&&s.exitedAt().isBefore(from)))continue;
            // Left and came back inside the period, or a deleted record: the lot's gain cannot be split reliably.
            if(s.intervals()>1||s.deleted())changed=true;
            boolean joined=s.inAt().isAfter(from);
            if(within(s.soldAt(),s.inAt(),to)) {
                weights.add(new WeightBoundary(s.cattleId(),s.inAt(),s.inKg(),s.soldAt(),s.saleKg(),joined,Exit.SOLD,true));
            } else if(within(s.exitedAt(),s.inAt(),to)) {
                boolean weighed=s.exitKg()!=null;
                weights.add(new WeightBoundary(s.cattleId(),s.inAt(),s.inKg(),s.exitedAt(),weighed?s.exitKg():s.inKg(),
                        joined,Exit.EXITED,weighed));
            } else if(s.leftAt()!=null&&s.leftAt().isBefore(to)) {
                weights.add(new WeightBoundary(s.cattleId(),s.inAt(),s.inKg(),s.leftAt(),s.movedKg(),joined,Exit.MOVED,true));
            } else {
                // Still counted as in the lot but no longer active, with no sale or exit on record: inconsistent.
                if(!"ACTIVE".equals(s.status())&&s.soldAt()==null&&s.exitedAt()==null)changed=true;
                weights.add(new WeightBoundary(s.cattleId(),s.inAt(),s.inKg(),to,s.endKg(),joined,Exit.NONE,true));
            }
        }
        var feed=jdbc.query("""
                select quantity_kg from daily_feed_logs where farm_id=? and production_batch_id=?
                  and status='ACTIVE' and fed_at>=? and fed_at<? order by fed_at,id
                """,(r,n)->new FeedAmount(r.getBigDecimal(1)),farm,batch,from,to);
        boolean confirmed=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from feed_completeness_confirmations where farm_id=? and production_batch_id=?
                  and period_from<=? and period_to>=? and invalidated_at is null)
                """,Boolean.class,farm,batch,from,to));
        // Feed work tasks scheduled in [from, to) for this lot drive completeness automatically when present.
        // A task belongs to the lot by its plan item; once accepted, also by what it produced (a re-handed-out plan
        // item releases the old task's lot from its spec, but its feed log and trough keep the lot).
        // poured = the bags reported on the task's first number step (the same step FeedChecks.report reads).
        var feedTasks=jdbc.query("""
                select wt.id,wt.scheduled_at,wt.due_at,wt.status,s.review_state,
                       coalesce(u.display_name,u.username) assignee_name,
                       exists(
                         select 1 from daily_feed_logs l
                         where l.farm_id=wt.farm_id and l.production_batch_id=? and l.status='ACTIVE'
                           and (l.work_task_id=wt.id or (l.work_task_id is null and s.handed_in_at is not null and l.fed_at=s.handed_in_at))
                       ) has_active_log,
                       (select case when jsonb_typeof(sub->'value')='number' then (sub->>'value')::numeric end
                          from jsonb_array_elements(coalesce(s.submitted,'[]'::jsonb)) sub
                         where (sub->>'index')::int=(
                           select min(e.ord)-1 from jsonb_array_elements(coalesce(s.evidence,'[]'::jsonb)) with ordinality e(v,ord)
                            where e.v->>'kind'='num')
                         limit 1) poured
                from work_tasks wt
                join work_task_specs s on s.farm_id=wt.farm_id and s.work_task_id=wt.id
                left join farm_memberships fm on fm.farm_id=wt.farm_id and fm.id=wt.assigned_membership_id
                left join users u on u.id=fm.user_id
                where wt.farm_id=? and s.task_type='feed'
                  and wt.scheduled_at>=? and wt.scheduled_at<?
                  and (
                    s.production_batch_id=?
                    or (s.production_batch_id is null and (
                      exists(select 1 from lot_feed_troughs t
                             where t.farm_id=wt.farm_id and t.work_task_id=wt.id and t.production_batch_id=?)
                      or exists(select 1 from daily_feed_logs l
                             where l.farm_id=wt.farm_id and l.work_task_id=wt.id and l.production_batch_id=?)
                    ))
                  )
                order by wt.scheduled_at,wt.id
                """,(r,n)->new FeedTaskRow(
                r.getObject("id",UUID.class),
                r.getTimestamp("scheduled_at").toLocalDateTime(),
                r.getTimestamp("due_at")==null?null:r.getTimestamp("due_at").toLocalDateTime(),
                r.getString("status"),
                r.getString("review_state"),
                r.getString("assignee_name"),
                r.getBoolean("has_active_log"),
                r.getBigDecimal("poured")),
                batch,farm,from,to,batch,batch,batch);
        LocalDateTime now=clock.now();
        var openTasks=new ArrayList<OpenFeedTask>();
        for(var t:feedTasks) {
            if("CANCELLED".equals(t.status()))continue;
            if("ACCEPTED".equals(t.reviewState())) {
                // Accepted with nothing poured (or no number) books no feed log by design: the feeding is complete.
                if(t.hasActiveLog()||t.poured()==null||t.poured().signum()<=0)continue;
                openTasks.add(new OpenFeedTask(t.id(),t.scheduledAt(),t.assigneeName(),"MISSING_LOG"));
                continue;
            }
            String state;
            if("SUBMITTED".equals(t.reviewState()))state="SUBMITTED";
            else if("RETURNED".equals(t.reviewState()))state="RETURNED";
            else if((t.dueAt()!=null?t.dueAt():t.scheduledAt()).isBefore(now))state="LATE";
            else state="OPEN";
            openTasks.add(new OpenFeedTask(t.id(),t.scheduledAt(),t.assigneeName(),state));
        }
        // Approved current/history bounds own planned occurrences, including prior source dates.
        // Only schedules without a time rule may fall back to the legacy source clock/bounds.
        boolean missingOccurrence=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                  select 1 from feeding_schedules s
                  cross join lateral generate_series(?::date::timestamp,?::date::timestamp,interval '1 day') day
                  left join work_time_plans p on p.farm_id=s.farm_id and p.feeding_schedule_id=s.id
                  left join lateral (
                    select h.start_time from work_time_plan_history h
                    where h.farm_id=p.farm_id and h.plan_id=p.id
                      and h.first_date<=day::date and h.last_date>=day::date
                    order by h.first_date desc limit 1
                  ) history on true
                  cross join lateral (
                    select day::date+case
                      when p.first_date is not null and day::date>=p.effective_from
                        and day::date>=p.first_date and (p.last_date is null or day::date<=p.last_date)
                      then p.start_time
                      when history.start_time is not null then history.start_time
                      when p.first_date is null and day::date>=s.start_date
                        and (s.end_date is null or day::date<=s.end_date)
                        and (s.frequency='DAILY' or day::date=s.start_date)
                      then s.scheduled_time end occurrence_at
                  ) expected
                  where s.farm_id=? and s.production_batch_id=?
                    and (s.status<>'CANCELLED' or s.cancellation_effective_at is null
                      or expected.occurrence_at<=s.cancellation_effective_at)
                    and expected.occurrence_at>=? and expected.occurrence_at<?
                    and not exists(select 1 from daily_feed_logs l where l.farm_id=s.farm_id and l.schedule_id=s.id
                      and l.occurrence_at=expected.occurrence_at and l.status='ACTIVE' and l.fed_at>=? and l.fed_at<?))
                """,Boolean.class,from,to,farm,batch,from,to,from,to));
        return new Evidence(confirmed,known.getFirst(),changed,!missingOccurrence,weights,feed,!feedTasks.isEmpty(),openTasks);
    }

    private static boolean within(LocalDateTime at,LocalDateTime start,LocalDateTime end) {
        return at!=null&&!at.isBefore(start)&&at.isBefore(end);
    }

    private record FeedTaskRow(UUID id,LocalDateTime scheduledAt,LocalDateTime dueAt,String status,
                               String reviewState,String assigneeName,boolean hasActiveLog,BigDecimal poured) {}

    private record Span(UUID cattleId,int intervals,LocalDateTime leftAt,LocalDateTime inAt,String status,boolean deleted,
                        LocalDateTime soldAt,BigDecimal saleKg,LocalDateTime exitedAt,BigDecimal inKg,BigDecimal endKg,
                        BigDecimal movedKg,BigDecimal exitKg) {}
}
