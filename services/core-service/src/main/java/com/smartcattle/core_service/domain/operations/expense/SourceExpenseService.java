package com.smartcattle.core_service.domain.operations.expense;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Internal source hooks: callers hold the farm lock. No dependency on a source service or nested command receipt. */
@Service @RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class SourceExpenseService {
    private final JdbcTemplate jdbc;
    private final ExpenseRepository expenses;

    /** Only called after the cattle command has validated an unused mistaken profile. */
    public void voidMistakenIntake(UUID farm,UUID cattle,UUID actor) {
        String reason="Unused mistaken cattle profile deleted";
        var ids=jdbc.query("""
                update expense_records e set status='VOID',void_reason=?,voided_by=?,voided_at=now(),updated_at=now()
                from cattle_intake_records i
                where i.farm_id=? and i.cattle_id=? and e.farm_id=i.farm_id
                    and e.cattle_id=i.cattle_id and e.source_type='INTAKE' and e.source_id=i.id and e.status='ACTIVE'
                returning e.id
                """,(r,n)->r.getObject(1,UUID.class),reason,actor,farm,cattle);
        for(UUID id:ids)expenses.audit(farm,id,actor,"VOID",reason);
    }

    public void intake(UUID farm,UUID cattle,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=jdbc.update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,created_by,source_type,source_id,status)
                select ?,i.farm_id,i.cattle_id,'INTAKE',i.purchase_price,i.entry_date,'Cattle intake',i.created_by,'INTAKE',i.id,'ACTIVE'
                from cattle_intake_records i where i.farm_id=? and i.cattle_id=?
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,cattle);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen intake purchase price");
    }
    public void feed(UUID farm,UUID source,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=jdbc.update("""
                insert into expense_records(id,farm_id,barn_id,production_batch_id,category,amount,incurred_date,description,feed_type_id,
                    work_task_id,created_by,source_type,source_id,status,void_reason,voided_by,voided_at)
                select ?,f.farm_id,f.barn_id,f.production_batch_id,'FEED',f.cost_amount,f.fed_at::date,'Recorded feed cost',f.feed_type_id,
                    w.id,f.created_by,'FEED',f.id,case when f.status='VOIDED' then 'VOID' else 'ACTIVE' end,f.void_reason,f.voided_by,f.voided_at
                from daily_feed_logs f left join work_tasks w on w.farm_id=f.farm_id and w.feeding_schedule_id=f.schedule_id and w.scheduled_at=f.occurrence_at
                where f.farm_id=? and f.id=? on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen feed cost");
        var voided=jdbc.query("""
                update expense_records e set status='VOID',void_reason=f.void_reason,voided_by=f.voided_by,voided_at=f.voided_at,updated_at=now()
                from daily_feed_logs f where f.farm_id=? and f.id=? and f.status='VOIDED'
                    and e.farm_id=f.farm_id and e.source_type='FEED' and e.source_id=f.id and e.status='ACTIVE'
                returning e.id,e.void_reason
                """,(r,n)->new Object[]{r.getObject(1,UUID.class),r.getString(2)},farm,source);
        for(var row:voided)expenses.audit(farm,(UUID)row[0],actor,"VOID",(String)row[1]);
    }
    public void treatment(UUID farm,UUID source,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=jdbc.update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,medication_id,created_by,source_type,source_id,status)
                select ?,t.farm_id,t.cattle_id,'TREATMENT',t.cost_amount,t.started_at::date,'Recorded treatment cost',t.medication_id,t.created_by,'TREATMENT',t.id,'ACTIVE'
                from treatment_records t where t.farm_id=? and t.id=? and t.cost_amount is not null
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen treatment cost");
    }
}
