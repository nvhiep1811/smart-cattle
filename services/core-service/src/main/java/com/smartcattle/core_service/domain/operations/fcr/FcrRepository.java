package com.smartcattle.core_service.domain.operations.fcr;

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
        boolean missingOccurrence=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                  select 1 from feeding_schedules s
                  cross join lateral generate_series(greatest(s.start_date,?::date)::timestamp,
                      least(coalesce(s.end_date,?::date),?::date)::timestamp,interval '1 day') day
                  where s.farm_id=? and s.production_batch_id=?
                    and (s.status<>'CANCELLED' or s.cancellation_effective_at is null
                      or day::date+s.scheduled_time<=s.cancellation_effective_at)
                    and day::date+s.scheduled_time>=? and day::date+s.scheduled_time<?
                    and not exists(select 1 from daily_feed_logs l where l.farm_id=s.farm_id and l.schedule_id=s.id
                      and l.occurrence_at=day::date+s.scheduled_time and l.status='ACTIVE' and l.fed_at>=? and l.fed_at<?))
                """,Boolean.class,from,to,to,farm,batch,from,to,from,to));
        return new Evidence(confirmed,known.getFirst(),changed,!missingOccurrence,weights,feed);
    }
}
