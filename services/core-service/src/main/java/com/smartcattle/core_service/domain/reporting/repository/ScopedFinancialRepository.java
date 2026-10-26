package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos.*;

@Repository
@RequiredArgsConstructor
public class ScopedFinancialRepository {
    private final JdbcTemplate jdbc;

    public Report report(UUID farm,Scope scope,UUID id,LocalDate from,LocalDate to) {
        // Both table names are internal constants, never interpolated request values.
        String exists=scope==Scope.CATTLE
                ? "select exists(select 1 from cattle where farm_id=? and id=? and deleted_at is null)"
                : "select exists(select 1 from production_batches where farm_id=? and id=?)";
        if(!Boolean.TRUE.equals(jdbc.queryForObject(exists,Boolean.class,farm,id)))throw new OperationsNotFoundException();
        var costs=jdbc.query(COSTS,(r,n)->new CostGroup(r.getString("reason"),r.getLong("records"),r.getBigDecimal("amount"),
                r.getBigDecimal("cattle_amount"),r.getBigDecimal("batch_direct"),r.getBigDecimal("batch_attributed"),r.getBigDecimal("barn_amount"),r.getBigDecimal("general_amount")),farm,from,to,id,id,id);
        var sales=jdbc.query(SALES,(r,n)->new SaleGroup(r.getString("reason"),r.getLong("records"),r.getBigDecimal("amount"),
                r.getBigDecimal("cattle_amount"),r.getBigDecimal("batch_amount")),farm,from.atStartOfDay(),to.atStartOfDay(),id,id);
        BigDecimal direct=BigDecimal.ZERO,attributed=BigDecimal.ZERO,barn=BigDecimal.ZERO,general=BigDecimal.ZERO,revenue=BigDecimal.ZERO;
        var unresolvedCosts=new ArrayList<Unresolved>();var unresolvedSales=new ArrayList<Unresolved>();
        for(var row:costs) {
            direct=direct.add(scope==Scope.CATTLE?row.cattle():row.batchDirect());
            if(scope==Scope.PRODUCTION_BATCH)attributed=attributed.add(row.batchAttributed());
            barn=barn.add(row.barn());general=general.add(row.general());
            if(row.reason()!=null)unresolvedCosts.add(new Unresolved(row.reason(),row.count(),row.amount()));
        }
        for(var row:sales) {
            revenue=revenue.add(scope==Scope.CATTLE?row.cattle():row.batch());
            if(row.reason()!=null)unresolvedSales.add(new Unresolved(row.reason(),row.count(),row.amount()));
        }
        BigDecimal identified=direct.add(attributed);
        return new Report(scope,id,farm,from,to,"VND",revenue,direct,attributed,identified,revenue.subtract(identified),
                new FarmContext(barn,general,List.copyOf(unresolvedCosts),List.copyOf(unresolvedSales)),
                "IDENTIFIED_PERIOD_DIFFERENCE_NOT_PROFIT","NO_AUTOMATIC_ALLOCATION");
    }

    // Full-date coverage is deliberate: incurred_date has no time-of-day to disambiguate a change.
    private static final String COSTS="""
            with resolved as (
              select e.*,
                case when e.cattle_id is null then null
                     when h.covered=1 and h.batch is not null then null
                     when h.covered=1 then 'NO_BATCH'
                     when h.overlap_count=0 then 'NO_HISTORY'
                     else 'PARTIAL_OR_AMBIGUOUS_HISTORY' end reason,
                case when h.covered=1 then h.batch else null end assigned_batch
              from expense_records e
              left join lateral (
                select count(*) overlap_count,
                  count(*) filter(where m.effective_from<=e.incurred_date::timestamp
                    and (m.effective_to is null or m.effective_to>=(e.incurred_date+1)::timestamp)) covered,
                  (array_agg(m.production_batch_id) filter(where m.effective_from<=e.incurred_date::timestamp
                    and (m.effective_to is null or m.effective_to>=(e.incurred_date+1)::timestamp)))[1] batch
                from cattle_batch_memberships m where m.farm_id=e.farm_id and m.cattle_id=e.cattle_id
                  and m.effective_from<(e.incurred_date+1)::timestamp
                  and (m.effective_to is null or m.effective_to>e.incurred_date::timestamp)
              ) h on true
              where e.farm_id=? and e.status='ACTIVE' and e.incurred_date>=? and e.incurred_date<?
            )
            select reason,count(*) records,sum(amount) amount,
              coalesce(sum(amount) filter(where cattle_id=?),0) cattle_amount,
              coalesce(sum(amount) filter(where production_batch_id=?),0) batch_direct,
              coalesce(sum(amount) filter(where assigned_batch=?),0) batch_attributed,
              coalesce(sum(amount) filter(where barn_id is not null),0) barn_amount,
              coalesce(sum(amount) filter(where cattle_id is null and barn_id is null and production_batch_id is null),0) general_amount
            from resolved group by reason order by reason nulls last
            """;

    // Inclusive terminal endpoint: sale confirmation closes the membership exactly at sold_at.
    private static final String SALES="""
            with resolved as (
              select i.cattle_id,i.amount,
                case when h.matches=0 then 'NO_HISTORY' when h.matches>1 then 'AMBIGUOUS_HISTORY'
                     when h.batch is null then 'NO_BATCH' else null end reason,
                case when h.matches=1 then h.batch else null end assigned_batch
              from cattle_sale_items i join sale_transactions t on t.farm_id=i.farm_id and t.id=i.sale_transaction_id
              left join lateral (
                select count(*) matches,(array_agg(m.production_batch_id))[1] batch
                from cattle_batch_memberships m where m.farm_id=i.farm_id and m.cattle_id=i.cattle_id
                  and m.effective_from<=t.sold_at and (m.effective_to is null or m.effective_to>=t.sold_at)
              ) h on true
              where i.farm_id=? and t.sold_at>=? and t.sold_at<?
            )
            select reason,count(*) records,sum(amount) amount,
              coalesce(sum(amount) filter(where cattle_id=?),0) cattle_amount,
              coalesce(sum(amount) filter(where assigned_batch=?),0) batch_amount
            from resolved group by reason order by reason nulls last
            """;
    private record CostGroup(String reason,long count,BigDecimal amount,BigDecimal cattle,BigDecimal batchDirect,BigDecimal batchAttributed,BigDecimal barn,BigDecimal general) {}
    private record SaleGroup(String reason,long count,BigDecimal amount,BigDecimal cattle,BigDecimal batch) {}
}
