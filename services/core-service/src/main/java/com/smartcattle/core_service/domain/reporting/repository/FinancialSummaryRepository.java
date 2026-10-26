package com.smartcattle.core_service.domain.reporting.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialSummaryDtos.*;

@Repository
@RequiredArgsConstructor
public class FinancialSummaryRepository {
    private final JdbcTemplate jdbc;

    /** Caller provides a repeatable-read transaction; aggregates never join expense and sale rows. */
    public Summary summary(UUID farm,LocalDate from,LocalDate to) {
        var cost=jdbc.queryForObject("""
                select coalesce(sum(amount),0) total,
                    coalesce(sum(amount) filter(where cattle_id is not null),0) cattle,
                    coalesce(sum(amount) filter(where production_batch_id is not null),0) batch,
                    coalesce(sum(amount) filter(where barn_id is not null),0) barn,
                    coalesce(sum(amount) filter(where cattle_id is null and production_batch_id is null and barn_id is null),0) general
                from expense_records where farm_id=? and status='ACTIVE' and incurred_date>=? and incurred_date<?
                """,(r,n)->new Costs(r.getBigDecimal("total"),new ExpenseBreakdown(r.getBigDecimal("cattle"),r.getBigDecimal("batch"),r.getBigDecimal("barn"),r.getBigDecimal("general"))),farm,from,to);
        var sales=jdbc.queryForObject("""
                select count(*) transactions,coalesce(sum(cattle_count),0) cattle,
                    coalesce(sum(total_weight_kg),0) weight,coalesce(sum(total_amount),0) revenue
                from sale_transactions where farm_id=? and sold_at>=? and sold_at<?
                """,(r,n)->new Sales(r.getLong("transactions"),r.getLong("cattle"),r.getBigDecimal("weight"),r.getBigDecimal("revenue")),farm,from.atStartOfDay(),to.atStartOfDay());
        return new Summary(farm,from,to,"VND",sales.transactions(),sales.cattle(),sales.weight(),sales.revenue(),cost.total(),
                sales.revenue().subtract(cost.total()),cost.breakdown(),"PERIOD_DIFFERENCE_NOT_PROFIT","NO_AUTOMATIC_ALLOCATION");
    }
    private record Costs(BigDecimal total,ExpenseBreakdown breakdown) {}
    private record Sales(long transactions,long cattle,BigDecimal weight,BigDecimal revenue) {}
}
