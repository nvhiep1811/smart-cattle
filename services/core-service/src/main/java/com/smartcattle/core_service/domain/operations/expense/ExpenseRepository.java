package com.smartcattle.core_service.domain.operations.expense;

import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.ArrayList;
import java.time.LocalDate;
import java.math.BigDecimal;
import com.smartcattle.core_service.common.paging.PageResponse;
import static com.smartcattle.core_service.domain.operations.expense.ExpenseDtos.*;

@Repository @RequiredArgsConstructor
public class ExpenseRepository {
    private final JdbcTemplate jdbc;
    public enum Reference {
        BARN("barns"), CATTLE("cattle"), PRODUCTION_BATCH("production_batches"), FEED_TYPE("feed_types"), MEDICATION("medications");
        private final String table;
        Reference(String table) { this.table=table; }
    }
    public boolean referenceExists(UUID farm,Reference reference,UUID id) {
        // Identifiers are internal literals. SOLD/EXITED remain valid financial targets.
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+reference.table+" where farm_id=? and id=?"+
                (reference==Reference.CATTLE?" and deleted_at is null":"")+")",Boolean.class,farm,id));
    }
    public Expense get(UUID farm, UUID id) {
        return jdbc.query("select * from expense_records where farm_id=? and id=?",this::map,farm,id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    private Expense map(ResultSet r,int row) throws SQLException {
        return new Expense(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),
                r.getObject("barn_id",UUID.class),r.getObject("cattle_id",UUID.class),r.getObject("production_batch_id",UUID.class),
                r.getString("category"),r.getBigDecimal("amount"),r.getDate("incurred_date").toLocalDate(),r.getString("description"),
                r.getObject("feed_type_id",UUID.class),r.getObject("medication_id",UUID.class),r.getObject("work_task_id",UUID.class),
                r.getObject("created_by",UUID.class),r.getString("source_type"),r.getObject("source_id",UUID.class),r.getString("status"),
                instant(r,"created_at"),instant(r,"updated_at"),r.getString("void_reason"),r.getObject("voided_by",UUID.class),instant(r,"voided_at"));
    }
    private static Instant instant(ResultSet r,String column) throws SQLException {
        var time=r.getTimestamp(column);return time==null?null:time.toInstant();
    }
    public void create(UUID farm,UUID id,UUID actor,CreateRequest r) {
        jdbc.update("""
                insert into expense_records(id,farm_id,barn_id,cattle_id,production_batch_id,category,amount,incurred_date,
                    description,feed_type_id,medication_id,work_task_id,created_by,status)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,'ACTIVE')
                """,id,farm,r.barnId(),r.cattleId(),r.productionBatchId(),r.category().trim(),r.amount(),r.incurredDate(),
                r.description().trim(),r.feedTypeId(),r.medicationId(),r.workTaskId(),actor);
    }
    public void audit(UUID farm,UUID id,UUID actor,String action,String detail) {
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,?,'EXPENSE',?,?)",
                UUID.randomUUID(),farm,actor,action,id,detail);
    }
    // All identifiers in this predicate are internal SQL. Assignment alone does not widen source scope.
    private static final String MATCH_TASK_SCOPE="""
            ((f.id is not null and e.barn_id is not distinct from f.barn_id
                and e.production_batch_id is not distinct from f.production_batch_id and e.cattle_id is null
                and (e.feed_type_id is null or e.feed_type_id=f.feed_type_id))
             or (c.id is not null and e.barn_id is not distinct from c.barn_id
                and e.cattle_id is not distinct from c.cattle_id and e.production_batch_id is null)
             or (v.id is not null and e.production_batch_id is null and
                ((v.target_scope='FARM' and e.barn_id is null and e.cattle_id is null)
                 or (v.target_scope='BARN' and e.barn_id=v.barn_id and e.cattle_id is null)
                 or (v.target_scope='CATTLE' and e.barn_id is null and exists
                    (select 1 from vaccination_targets vt where vt.farm_id=v.farm_id and vt.schedule_id=v.id
                        and vt.cattle_id=e.cattle_id and vt.selected=true)))))
            """;
    private static final String TASK_JOINS="""
            from work_tasks w
            join farm_memberships m on m.farm_id=w.farm_id and m.id=w.assigned_membership_id
            join users u on u.id=m.user_id
            left join feeding_schedules f on f.farm_id=w.farm_id and f.id=w.feeding_schedule_id
            left join care_schedules c on c.farm_id=w.farm_id and c.id=w.care_schedule_id
            left join vaccination_schedules v on v.farm_id=w.farm_id and v.id=w.vaccination_schedule_id
            """;
    private static final String CURRENT_TASK="""
            w.farm_id=e.farm_id and w.id=e.work_task_id and w.status<>'CANCELLED'
            and m.status='ACTIVE' and u.enabled=true
            """;
    public boolean assignedScope(UUID farm,UUID actor,boolean owner,CreateRequest request) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from
                (select ?::uuid farm_id,?::uuid work_task_id,?::uuid barn_id,?::uuid cattle_id,
                    ?::uuid production_batch_id,?::uuid feed_type_id) e
                where exists(select 1
                """+TASK_JOINS+" where "+CURRENT_TASK+" and (? or m.user_id=?) and "+MATCH_TASK_SCOPE+"))",
                Boolean.class,farm,request.workTaskId(),request.barnId(),request.cattleId(),request.productionBatchId(),request.feedTypeId(),owner,actor));
    }
    private static final String VISIBLE="(e.created_by=? or exists(select 1 "+TASK_JOINS+" where "+CURRENT_TASK+
            " and m.user_id=? and "+MATCH_TASK_SCOPE+"))";
    public boolean visible(UUID farm,UUID id,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from expense_records e where e.farm_id=? and e.id=? and "+VISIBLE+")",Boolean.class,farm,id,actor,actor));
    }
    public PageResponse<Expense> list(UUID farm,UUID worker,int page,int size) {
        PageResponse.validate(page,size);
        String where=" where e.farm_id=?"+(worker==null?"":" and "+VISIBLE);
        var args=new ArrayList<Object>();args.add(farm);if(worker!=null){args.add(worker);args.add(worker);}
        long total=jdbc.queryForObject("select count(*) from expense_records e"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        return PageResponse.of(jdbc.query("select e.* from expense_records e"+where+" order by e.created_at,e.id limit ? offset ?",this::map,args.toArray()),page,size,total);
    }
    public void patch(UUID farm,UUID id,String category,BigDecimal amount,LocalDate date,String description) {
        jdbc.update("update expense_records set category=?,amount=?,incurred_date=?,description=?,updated_at=now() where farm_id=? and id=?",
                category,amount,date,description,farm,id);
    }
    public void voidManual(UUID farm,UUID id,UUID actor,String reason) {
        jdbc.update("update expense_records set status='VOID',void_reason=?,voided_by=?,voided_at=now(),updated_at=now() where farm_id=? and id=?",reason,actor,farm,id);
    }
    public BigDecimal total(UUID farm,LocalDate from,LocalDate to) {
        return jdbc.queryForObject("select coalesce(sum(amount),0) from expense_records where farm_id=? and status='ACTIVE' and incurred_date>=? and incurred_date<?",BigDecimal.class,farm,from,to);
    }
}
