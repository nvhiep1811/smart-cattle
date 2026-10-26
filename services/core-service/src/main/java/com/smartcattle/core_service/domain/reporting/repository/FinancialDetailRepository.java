package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialDetailDtos.*;

@Repository
@RequiredArgsConstructor
public class FinancialDetailRepository {
    private final JdbcTemplate jdbc;
    // Reused verbatim by totals and rows. Never interpolate request values or SQL identifiers.
    private static final String EXPENSE_SOURCE = """
            from expense_records
            where farm_id=? and status='ACTIVE' and incurred_date>=? and incurred_date<?
            """;
    private static final String SALE_SOURCE = """
            from sale_transactions where farm_id=? and sold_at>=? and sold_at<?
            """;

    /** Service supplies a repeatable-read transaction for totals and page consistency. */
    public Expenses expenses(UUID farm, LocalDate from, LocalDate to, int page, int size) {
        var totals=jdbc.queryForObject("select count(*) count, coalesce(sum(amount),0) amount "+EXPENSE_SOURCE,
                (r,n)->new ExpenseTotals(r.getLong("count"),r.getBigDecimal("amount")),farm,from,to);
        var rows=jdbc.query("""
                select id,incurred_date,category,amount,description,cattle_id,barn_id,
                    production_batch_id,source_type,source_id
                """+EXPENSE_SOURCE+" order by incurred_date desc,id desc limit ? offset ?",
                (r,n)->new ExpenseRow(r.getObject("id",UUID.class),r.getDate("incurred_date").toLocalDate(),
                        r.getString("category"),r.getBigDecimal("amount"),r.getString("description"),
                        r.getObject("cattle_id",UUID.class),r.getObject("barn_id",UUID.class),
                        r.getObject("production_batch_id",UUID.class),r.getString("source_type"),r.getObject("source_id",UUID.class)),
                farm,from,to,size,(long)page*size);
        return new Expenses(farm,from,to,"VND",totals.amount(),PageResponse.of(rows,page,size,totals.count()));
    }

    public Sales sales(UUID farm, LocalDate from, LocalDate to, int page, int size) {
        // Confirmed headers only: no join to sale items, plans, or previews that could multiply money.
        var totals=jdbc.queryForObject("""
                select count(*) count,coalesce(sum(total_amount),0) amount,
                    coalesce(sum(cattle_count),0) cattle,coalesce(sum(total_weight_kg),0) weight
                """+SALE_SOURCE,(r,n)->new SaleTotals(r.getLong("count"),r.getBigDecimal("amount"),
                        r.getLong("cattle"),r.getBigDecimal("weight")),farm,from.atStartOfDay(),to.atStartOfDay());
        var rows=jdbc.query("""
                select id,sold_at,buyer_info,document_code,cattle_count,total_weight_kg,total_amount
                """+SALE_SOURCE+" order by sold_at desc,id desc limit ? offset ?",
                (r,n)->new SaleRow(r.getObject("id",UUID.class),r.getTimestamp("sold_at").toLocalDateTime(),
                        r.getString("buyer_info"),r.getString("document_code"),r.getInt("cattle_count"),
                        r.getBigDecimal("total_weight_kg"),r.getBigDecimal("total_amount")),
                farm,from.atStartOfDay(),to.atStartOfDay(),size,(long)page*size);
        return new Sales(farm,from,to,"VND",totals.amount(),totals.cattle(),totals.weight(),PageResponse.of(rows,page,size,totals.count()));
    }
    private record ExpenseTotals(long count, BigDecimal amount) {}
    private record SaleTotals(long count, BigDecimal amount, long cattle, BigDecimal weight) {}
}
