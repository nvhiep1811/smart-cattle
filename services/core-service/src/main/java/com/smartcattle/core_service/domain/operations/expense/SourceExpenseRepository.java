package com.smartcattle.core_service.domain.operations.expense;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Source expense writes; caller retains the farm lock, transaction and audit orchestration. */
@Repository
@RequiredArgsConstructor
public class SourceExpenseRepository {
    private final JdbcTemplate jdbc;
    public record VoidedExpense(UUID id,String reason) { }

    public List<UUID> voidMistakenIntake(UUID farm,UUID cattle,UUID actor,String reason) {
        return jdbc.query("""
                update expense_records e set status='VOID',void_reason=?,voided_by=?,voided_at=now(),updated_at=now()
                from cattle_intake_records i
                where i.farm_id=? and i.cattle_id=? and e.farm_id=i.farm_id
                    and e.cattle_id=i.cattle_id and e.source_type='INTAKE' and e.source_id=i.id and e.status='ACTIVE'
                returning e.id
                """,(r,n)->r.getObject(1,UUID.class),reason,actor,farm,cattle);
    }
    public int insertIntake(UUID id,UUID farm,UUID cattle) {
        return jdbc.update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,created_by,source_type,source_id,status)
                select ?,i.farm_id,i.cattle_id,'INTAKE',i.purchase_price,i.entry_date,'Cattle intake',i.created_by,'INTAKE',i.id,'ACTIVE'
                from cattle_intake_records i where i.farm_id=? and i.cattle_id=?
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,cattle);
    }
    public int insertFeed(UUID id,UUID farm,UUID source) {
        return jdbc.update("""
                insert into expense_records(id,farm_id,barn_id,production_batch_id,category,amount,incurred_date,description,feed_type_id,
                    work_task_id,created_by,source_type,source_id,status,void_reason,voided_by,voided_at)
                select ?,f.farm_id,f.barn_id,f.production_batch_id,'FEED',f.cost_amount,f.fed_at::date,'Recorded feed cost',f.feed_type_id,
                    w.id,f.created_by,'FEED',f.id,case when f.status='VOIDED' then 'VOID' else 'ACTIVE' end,f.void_reason,f.voided_by,f.voided_at
                from daily_feed_logs f left join work_tasks w on w.farm_id=f.farm_id and w.feeding_schedule_id=f.schedule_id and w.scheduled_at=f.occurrence_at
                where f.farm_id=? and f.id=? on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
    }
    public List<VoidedExpense> voidFeed(UUID farm,UUID source) {
        return jdbc.query("""
                update expense_records e set status='VOID',void_reason=f.void_reason,voided_by=f.voided_by,voided_at=f.voided_at,updated_at=now()
                from daily_feed_logs f where f.farm_id=? and f.id=? and f.status='VOIDED'
                    and e.farm_id=f.farm_id and e.source_type='FEED' and e.source_id=f.id and e.status='ACTIVE'
                returning e.id,e.void_reason
                """,(r,n)->new VoidedExpense(r.getObject(1,UUID.class),r.getString(2)),farm,source);
    }
    public int insertTreatment(UUID id,UUID farm,UUID source) {
        return jdbc.update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,medication_id,created_by,source_type,source_id,status)
                select ?,t.farm_id,t.cattle_id,'TREATMENT',t.cost_amount,t.started_at::date,'Recorded treatment cost',t.medication_id,t.created_by,'TREATMENT',t.id,'ACTIVE'
                from treatment_records t where t.farm_id=? and t.id=? and t.cost_amount is not null
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
    }

    public List<UUID> reconcileTreatment(UUID farm,UUID source,UUID actor,String reason) {
        return jdbc.query("""
                UPDATE expense_records e SET amount=t.cost_amount,incurred_date=t.started_at::date,
                    status=CASE WHEN t.record_status='VOIDED' THEN 'VOID' ELSE 'ACTIVE' END,
                    void_reason=CASE WHEN t.record_status='VOIDED' THEN ? ELSE NULL END,
                    voided_by=CASE WHEN t.record_status='VOIDED' THEN CAST(? AS uuid) ELSE NULL END,
                    voided_at=CASE WHEN t.record_status='VOIDED' THEN clock_timestamp() ELSE NULL END,
                    updated_at=clock_timestamp()
                FROM treatment_records t WHERE t.farm_id=? AND t.id=? AND t.cost_amount IS NOT NULL
                  AND e.farm_id=t.farm_id AND e.source_type='TREATMENT' AND e.source_id=t.id
                  AND (e.amount IS DISTINCT FROM t.cost_amount OR e.incurred_date IS DISTINCT FROM t.started_at::date
                    OR e.status IS DISTINCT FROM CASE WHEN t.record_status='VOIDED' THEN 'VOID' ELSE 'ACTIVE' END)
                RETURNING e.id
                """,(row,index)->row.getObject(1,UUID.class),reason,actor,farm,source);
    }
}
