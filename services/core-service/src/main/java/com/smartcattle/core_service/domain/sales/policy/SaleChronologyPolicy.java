package com.smartcattle.core_service.domain.sales.policy;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

/** Caller holds the farm lock. Actual per-cattle chronology, never audit timestamps or future schedules. */
@Component @RequiredArgsConstructor
public class SaleChronologyPolicy {
    private final JdbcTemplate jdbc;
    private final OperationsClock clock;
    public String check(UUID farm,UUID cattle,LocalDateTime at) {
        valid(at!=null&&!at.isAfter(clock.now())&&at.getNano()%1000==0,"Terminal event time must not be future and supports at most microsecond precision");
        Objects.requireNonNull(at);
        var rows=jdbc.query("""
                select c.code,c.status,i.entry_date from cattle c
                join cattle_intake_records i on i.farm_id=c.farm_id and i.cattle_id=c.id
                where c.farm_id=? and c.id=? and c.deleted_at is null for update of c
                """,(r,n)->new Cattle(r.getString(1),r.getString(2),r.getObject(3,LocalDate.class)),farm,cattle);
        if(rows.isEmpty())throw new OperationsNotFoundException();var c=rows.getFirst();
        valid(!at.toLocalDate().isBefore(c.entry()),"Terminal event must not precede cattle intake");
        available(c.status().equals("ACTIVE"),"Cattle is no longer active: "+c.code());
        boolean terminal=Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from cattle_sale_items where farm_id=? and cattle_id=?)
                    or exists(select 1 from cattle_exit_records where farm_id=? and cattle_id=?)
                """,Boolean.class,farm,cattle,farm,cattle));
        available(!terminal,"Cattle already has a terminal record: "+c.code());
        var current=jdbc.query("select effective_from from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_to is null for update",
                (r,n)->r.getTimestamp(1).toLocalDateTime(),farm,cattle);
        available(current.size()==1&&!current.getFirst().isAfter(at),"Terminal event precedes known current batch history: "+c.code());
        var last=jdbc.queryForObject("""
                select max(event_at) from (
                  select measured_at event_at from growth_records where farm_id=? and cattle_id=?
                  union all select moved_at from cattle_movement_records where farm_id=? and cattle_id=?
                  union all select observed_at from health_records where farm_id=? and cattle_id=? and record_status='ACTIVE'
                  union all select performed_at from care_records where farm_id=? and cattle_id=? and record_status='ACTIVE'
                  union all select vaccinated_at from vaccination_records where farm_id=? and cattle_id=? and record_status='ACTIVE'
                  union all select greatest(started_at,ended_at) from treatment_records where farm_id=? and cattle_id=? and record_status='ACTIVE'
                ) events
                """,LocalDateTime.class,farm,cattle,farm,cattle,farm,cattle,farm,cattle,farm,cattle,farm,cattle);
        available(last==null||!last.isAfter(at),"Recorded animal activity is later than terminal event: "+c.code());
        return c.code();
    }
    /** Ends the cow's current lot history at the event; returns the lot it was in (null without one). */
    public UUID closeAt(UUID farm,UUID cattle,LocalDateTime at) {
        var lots=jdbc.query("select production_batch_id from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_to is null",
                (r,n)->r.getObject(1,UUID.class),farm,cattle);
        int changed=jdbc.update("update cattle_batch_memberships set effective_to=? where farm_id=? and cattle_id=? and effective_to is null and effective_from<=?",at,farm,cattle,at);
        available(changed==1,"Current batch history changed before confirmation");
        return lots.getFirst();
    }
    private record Cattle(String code,String status,LocalDate entry) {}
}
