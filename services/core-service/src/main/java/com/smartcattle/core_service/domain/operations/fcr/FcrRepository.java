package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationDtos.Confirmation;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.fcr.FcrPolicy.*;

@Repository @RequiredArgsConstructor
public class FcrRepository {
    private final JdbcTemplate jdbc;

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
        boolean changed=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from cattle_batch_memberships h join cattle c on c.farm_id=h.farm_id and c.id=h.cattle_id
                where h.farm_id=? and h.production_batch_id=? and h.effective_from<? and (h.effective_to is null or h.effective_to>?)
                  and (h.effective_from>? or h.effective_to<? or (h.effective_to is null and (c.status<>'ACTIVE' or c.deleted_at is not null))))
                """,Boolean.class,farm,batch,to,from,from,to));
        var weights=jdbc.query("""
                with members as (
                  select distinct cattle_id from cattle_batch_memberships where farm_id=? and production_batch_id=?
                    and effective_from<? and (effective_to is null or effective_to>?)
                )
                select m.cattle_id,a.weight,b.weight from members m
                left join lateral (
                  select weight from (
                    select weight_kg weight,1 priority from growth_records where farm_id=? and cattle_id=m.cattle_id and measured_at=?
                    union all select initial_weight_kg,0 from cattle_intake_records where farm_id=? and cattle_id=m.cattle_id and entry_date::timestamp=?
                  ) samples order by priority desc limit 1
                ) a on true
                left join lateral (
                  select weight from (
                    select weight_kg weight,1 priority from growth_records where farm_id=? and cattle_id=m.cattle_id and measured_at=?
                    union all select initial_weight_kg,0 from cattle_intake_records where farm_id=? and cattle_id=m.cattle_id and entry_date::timestamp=?
                  ) samples order by priority desc limit 1
                ) b on true order by m.cattle_id
                """,(r,n)->new WeightBoundary(r.getObject(1,UUID.class),from,r.getBigDecimal(2),to,r.getBigDecimal(3)),
                farm,batch,to,from,farm,from,farm,from,farm,to,farm,to);
        var feed=jdbc.query("""
                select quantity_kg from daily_feed_logs where farm_id=? and production_batch_id=?
                  and status='ACTIVE' and fed_at>=? and fed_at<? order by fed_at,id
                """,(r,n)->new FeedAmount(r.getBigDecimal(1)),farm,batch,from,to);
        boolean confirmed=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from feed_completeness_confirmations where farm_id=? and production_batch_id=?
                  and period_from=? and period_to=? and invalidated_at is null)
                """,Boolean.class,farm,batch,from,to));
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
        return new Evidence(confirmed,known.getFirst(),changed,!missingOccurrence,weights,feed);
    }
}
