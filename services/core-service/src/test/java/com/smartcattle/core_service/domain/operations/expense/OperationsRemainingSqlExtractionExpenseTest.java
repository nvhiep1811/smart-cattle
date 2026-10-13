package com.smartcattle.core_service.domain.operations.expense;

import com.smartcattle.core_service.domain.operations.expense.ExpenseRepository.Reference;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperationsRemainingSqlExtractionExpenseTest {
    private final UUID farm=UUID.randomUUID(), cattle=UUID.randomUUID(), source=UUID.randomUUID(),actor=UUID.randomUUID();

    @Test void cattleReferenceExcludesDeletedButDoesNotExcludeSoldOrExited() {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(farm),eq(cattle))).thenReturn(true);
        assertThat(new ExpenseRepository(jdbc).referenceExists(farm,Reference.CATTLE,cattle)).isTrue();
        verify(jdbc).queryForObject("select exists(select 1 from cattle where farm_id=? and id=? and deleted_at is null)",Boolean.class,farm,cattle);
    }

    @Test void nonCattleReferenceHasOnlyFarmAndIdPredicatesAndNullMeansFalse() {
        var jdbc=mock(JdbcTemplate.class);
        assertThat(new ExpenseRepository(jdbc).referenceExists(farm,Reference.BARN,source)).isFalse();
        verify(jdbc).queryForObject("select exists(select 1 from barns where farm_id=? and id=?)",Boolean.class,farm,source);
    }

    @Test void feedInsertKeepsConflictIdentityAndFrozenVoidedSourceValues() {
        var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        assertThat(new SourceExpenseRepository(jdbc).insertFeed(id,farm,source)).isEqualTo(1);
        verify(jdbc).update("""
                insert into expense_records(id,farm_id,barn_id,production_batch_id,category,amount,incurred_date,description,feed_type_id,
                    work_task_id,created_by,source_type,source_id,status,void_reason,voided_by,voided_at)
                select ?,f.farm_id,f.barn_id,f.production_batch_id,'FEED',f.cost_amount,f.fed_at::date,'Recorded feed cost',f.feed_type_id,
                    w.id,f.created_by,'FEED',f.id,case when f.status='VOIDED' then 'VOID' else 'ACTIVE' end,f.void_reason,f.voided_by,f.voided_at
                from daily_feed_logs f left join work_tasks w on w.farm_id=f.farm_id and w.feeding_schedule_id=f.schedule_id and w.scheduled_at=f.occurrence_at
                where f.farm_id=? and f.id=? on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
    }

    @Test void feedVoidRetainsAtomicActivePredicateAndNullableReasonMapping() throws Exception {
        var jdbc=mock(JdbcTemplate.class);UUID expense=UUID.randomUUID();
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("""
                update expense_records e set status='VOID',void_reason=f.void_reason,voided_by=f.voided_by,voided_at=f.voided_at,updated_at=now()
                from daily_feed_logs f where f.farm_id=? and f.id=? and f.status='VOIDED'
                    and e.farm_id=f.farm_id and e.source_type='FEED' and e.source_id=f.id and e.status='ACTIVE'
                returning e.id,e.void_reason
                """);
            assertThat(List.of(call.getArguments()).subList(2,4)).containsExactly(farm,source);
            var row=mock(ResultSet.class);when(row.getObject(1,UUID.class)).thenReturn(expense);
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        assertThat(new SourceExpenseRepository(jdbc).voidFeed(farm,source))
                .containsExactly(new SourceExpenseRepository.VoidedExpense(expense,null));
    }

    @Test void feedAuditsOnlyNewInsertThenEachActuallyVoidedRowInReturnedOrder() {
        var sources=mock(SourceExpenseRepository.class);var expenses=mock(ExpenseRepository.class);
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        when(sources.insertFeed(any(),eq(farm),eq(source))).thenReturn(1);
        when(sources.voidFeed(farm,source)).thenReturn(List.of(new SourceExpenseRepository.VoidedExpense(first,"correction"),
                new SourceExpenseRepository.VoidedExpense(second,null)));
        new SourceExpenseService(sources,expenses).feed(farm,source,actor);
        var order=inOrder(sources,expenses);
        order.verify(sources).insertFeed(any(),eq(farm),eq(source));
        order.verify(expenses).audit(eq(farm),any(),eq(actor),eq("CREATE"),eq("Frozen feed cost"));
        order.verify(sources).voidFeed(farm,source);
        order.verify(expenses).audit(farm,first,actor,"VOID","correction");
        order.verify(expenses).audit(farm,second,actor,"VOID",null);
    }

    @Test void conflictReplayStillReconcilesVoidButDoesNotDuplicateCreateAudit() {
        var sources=mock(SourceExpenseRepository.class);var expenses=mock(ExpenseRepository.class);
        when(sources.voidFeed(farm,source)).thenReturn(List.of());
        new SourceExpenseService(sources,expenses).feed(farm,source,actor);
        verify(sources).voidFeed(farm,source);verifyNoInteractions(expenses);
    }

    @Test void intakeInsertFreezesOriginalPriceDateAndCreatorWithSourceConflictKey() {
        var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        assertThat(new SourceExpenseRepository(jdbc).insertIntake(id,farm,cattle)).isEqualTo(1);
        verify(jdbc).update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,created_by,source_type,source_id,status)
                select ?,i.farm_id,i.cattle_id,'INTAKE',i.purchase_price,i.entry_date,'Cattle intake',i.created_by,'INTAKE',i.id,'ACTIVE'
                from cattle_intake_records i where i.farm_id=? and i.cattle_id=?
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,cattle);
    }

    @Test void treatmentInsertRetainsNonNullCostPredicateAndOriginalSourceCreator() {
        var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        assertThat(new SourceExpenseRepository(jdbc).insertTreatment(id,farm,source)).isEqualTo(1);
        verify(jdbc).update("""
                insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,medication_id,created_by,source_type,source_id,status)
                select ?,t.farm_id,t.cattle_id,'TREATMENT',t.cost_amount,t.started_at::date,'Recorded treatment cost',t.medication_id,t.created_by,'TREATMENT',t.id,'ACTIVE'
                from treatment_records t where t.farm_id=? and t.id=? and t.cost_amount is not null
                on conflict(farm_id,source_type,source_id) do nothing
                """,id,farm,source);
    }

    @Test void mistakenIntakeVoidKeepsTenantCattleSourceAndActivePredicatesAndReturnedIdMapping() throws Exception {
        var jdbc=mock(JdbcTemplate.class);UUID expense=UUID.randomUUID();
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("""
                update expense_records e set status='VOID',void_reason=?,voided_by=?,voided_at=now(),updated_at=now()
                from cattle_intake_records i
                where i.farm_id=? and i.cattle_id=? and e.farm_id=i.farm_id
                    and e.cattle_id=i.cattle_id and e.source_type='INTAKE' and e.source_id=i.id and e.status='ACTIVE'
                returning e.id
                """);
            assertThat(List.of(call.getArguments()).subList(2,6)).containsExactly("mistaken",actor,farm,cattle);
            var row=mock(ResultSet.class);when(row.getObject(1,UUID.class)).thenReturn(expense);
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        assertThat(new SourceExpenseRepository(jdbc).voidMistakenIntake(farm,cattle,actor,"mistaken")).containsExactly(expense);
    }
}
